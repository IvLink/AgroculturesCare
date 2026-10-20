"""Local pair backup/restore. No HTTP, Firebase, serial access or overwrite of existing paths."""
import argparse
import hashlib
import json
import os
import sqlite3
import shutil
import time
from contextlib import closing, contextmanager, ExitStack
from datetime import datetime, timezone, timedelta
from pathlib import Path
from uuid import uuid4
from .backup_validation import BackupError, require, metadata, validate_pair, strict_json, canonical_uuid, utc, HASH
from .device_policy import load_policy
from .restore_guard import restore_pending

API_FILE, PICO_FILE, POLICY_FILE = "api.sqlite3", "pico.sqlite3", "device-policy.json"
MANIFEST, REPORT = "manifest.json", "restore-report.json"
MAX_FILE_BYTES = 16 * 1024**3


class Deadline:
    def __init__(self, seconds):
        require(type(seconds) in (int,float) and 1 <= seconds <= 3600, "invalid_backup_timeout")
        self.end = time.monotonic()+seconds

    def check(self, *args):
        if time.monotonic() >= self.end:
            raise TimeoutError("backup_timeout")

    def interrupted(self):
        return int(time.monotonic() >= self.end)


def regular(path):
    path=Path(path).absolute()
    require(not path.is_symlink() and path.is_file() and 0 < path.stat().st_size <= MAX_FILE_BYTES, "missing_or_unsafe_file")
    return path.resolve(strict=True)


@contextmanager
def snapshot(path, deadline):
    path=regular(path)
    with closing(sqlite3.connect(path.as_uri()+"?mode=ro",uri=True,timeout=1)) as db:
        db.execute("PRAGMA trusted_schema=OFF")
        db.execute("PRAGMA query_only=ON")
        db.set_progress_handler(deadline.interrupted,10000)
        db.execute("BEGIN")
        db.execute("SELECT name FROM sqlite_master LIMIT 1").fetchall()  # Pin the WAL snapshot now.
        yield db


@contextmanager
def new_directory(destination):
    root=Path(destination).absolute()
    require(root.name not in ("", ".", "..") and root.parent.is_dir(), "destination_parent_required")
    resolved=root.resolve()
    require(not any((parent/".git").exists() for parent in (resolved,*resolved.parents)), "destination_inside_git_checkout")
    # mkdir is exclusive on both POSIX and Windows; never rename over an existing empty directory.
    root.mkdir(mode=0o700)
    try:
        yield root
    except BaseException:
        # Only fixed names in the directory CREATED BY THIS CALL. Never recursively remove user paths.
        names=[API_FILE,PICO_FILE,POLICY_FILE,MANIFEST,REPORT]
        names += [name+suffix for name in (API_FILE,PICO_FILE) for suffix in ("-wal","-shm","-journal")]
        for name in names:
            try: (root/name).unlink(missing_ok=True)
            except OSError: pass
        try: root.rmdir()
        except OSError: pass
        raise


def exclusive_file(path):
    return os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|getattr(os,"O_BINARY",0),0o600)


def write_json(path, data):
    with os.fdopen(exclusive_file(path),"w",encoding="utf-8",newline="\n") as output:
        json.dump(data,output,ensure_ascii=True,allow_nan=False,sort_keys=True,indent=2)
        output.write("\n")
        output.flush()
        os.fsync(output.fileno())


def sync_directory(root):
    if os.name != "nt":
        for path in (root,root.parent):
            fd=os.open(path,os.O_RDONLY|getattr(os,"O_DIRECTORY",0))
            try: os.fsync(fd)
            finally: os.close(fd)


def copy_database(source, target, deadline):
    deadline.check()
    require(database_bytes(source) <= MAX_FILE_BYTES, "snapshot_too_large")
    os.close(exclusive_file(target))
    with closing(sqlite3.connect(target)) as output:
        source.backup(output,pages=256,progress=deadline.check,sleep=0.05)
        output.execute("PRAGMA journal_mode=DELETE")
        output.commit()
    with target.open("r+b") as file:
        os.fsync(file.fileno())


def database_bytes(db):
    return db.execute("PRAGMA page_count").fetchone()[0] * db.execute("PRAGMA page_size").fetchone()[0]


def require_space(parent, *databases):
    needed=sum(database_bytes(db) for db in databases)
    require(all(database_bytes(db) <= MAX_FILE_BYTES for db in databases), "snapshot_too_large")
    require(shutil.disk_usage(parent).free >= needed+64*1024**2, "insufficient_backup_space")


def file_info(path, deadline):
    path=regular(path)
    digest=hashlib.sha256()
    with path.open("rb") as file:
        for chunk in iter(lambda:file.read(1024*1024),b""):
            deadline.check()
            digest.update(chunk)
    return {"bytes":path.stat().st_size,"sha256":digest.hexdigest()}


def read_json(path):
    path=regular(path)
    require(path.stat().st_size <= 65536, "metadata_file_too_large")
    return strict_json(path.read_text(encoding="utf-8"))


def policy_for(info, path):
    if info["policy_id"] == "disabled":
        require(path is None, "unexpected_policy_for_disabled_database")
        return None
    require(path is not None, "explicit_policy_file_required")
    # Validate the operator file before publishing it, and never bundle a private key/environment file.
    regular(path)
    require(Path(path).stat().st_size <= 65536, "policy_file_too_large")
    policy=load_policy(path,info["board_id"])
    require(policy.fingerprint == info["policy_id"], "policy_fingerprint_mismatch")
    return policy.model_copy(update={"push_enabled":False})


def create_backup(api_database, pico_database, destination, *, source, board_id, policy_file=None,
                  timeout=120, clock=lambda:datetime.now(timezone.utc)):
    deadline=Deadline(timeout)
    api_path,pico_path=regular(api_database),regular(pico_database)
    require(not api_path.samefile(pico_path), "api_and_acquisition_must_differ")
    target=Path(destination).resolve()
    require(not any((path.parent/MANIFEST).exists() and target.is_relative_to(path.parent) for path in (api_path,pico_path)), "destination_inside_backup")
    # API FIRST, acquisition SECOND: the acquisition snapshot must contain the API's imported prefix.
    # Read transactions pin stable WAL snapshots while normal writers can continue independently.
    with ExitStack() as stack:
        api=stack.enter_context(snapshot(api_path,deadline))
        pico=stack.enter_context(snapshot(pico_path,deadline))
        created=clock()  # Must be after both snapshots, not before a concurrent writer's last commit.
        identity,_=metadata(api,pico,source,board_id)
        policy=policy_for(identity,policy_file)
        require_space(Path(destination).absolute().parent,api,pico)
        with new_directory(destination) as root:
            copy_database(api,root/API_FILE,deadline)
            copy_database(pico,root/PICO_FILE,deadline)
            if policy:
                write_json(root/POLICY_FILE,policy.model_dump())
            with snapshot(root/API_FILE,deadline) as saved_api, snapshot(root/PICO_FILE,deadline) as saved_pico:
                info=validate_pair(saved_api,saved_pico,source=source,board=board_id,now=created,check=deadline.check)
            names=[API_FILE,PICO_FILE]+([POLICY_FILE] if policy else [])
            manifest={"format":"agro-site-pair","version":1,"bundle_id":str(uuid4()),"created_at":created.isoformat(),
                      "info":info,"files":{name:file_info(root/name,deadline) for name in names}}
            # Written last: no incomplete directory is accepted as a valid backup bundle.
            write_json(root/MANIFEST,manifest)
            sync_directory(root)
            return summary(manifest)


def inspect_bundle(bundle, source, board_id, deadline):
    root=Path(bundle).absolute()
    require(not root.is_symlink() and root.is_dir(), "backup_directory_required")
    manifest=read_json(root/MANIFEST)
    require(type(manifest) is dict and set(manifest)=={"format","version","bundle_id","created_at","info","files"}, "invalid_manifest")
    require(manifest["format"]=="agro-site-pair" and type(manifest["version"]) is int and manifest["version"]==1, "unsupported_manifest")
    canonical_uuid(manifest["bundle_id"])
    utc(manifest["created_at"])
    info=manifest["info"]
    require(type(info) is dict and info.get("source")==source and info.get("board_id")==board_id, "backup_source_board_mismatch")
    names={API_FILE,PICO_FILE} | ({POLICY_FILE} if info.get("policy_id")!="disabled" else set())
    require(type(manifest["files"]) is dict and set(manifest["files"])==names, "unexpected_manifest_files")
    require({path.name for path in root.iterdir()}==names|{MANIFEST}, "incomplete_or_modified_backup_directory")
    for name in names:
        record=manifest["files"][name]
        require(type(record) is dict and set(record)=={"bytes","sha256"} and type(record["bytes"]) is int
                and 0 < record["bytes"] <= MAX_FILE_BYTES and isinstance(record["sha256"],str) and HASH.fullmatch(record["sha256"]), "invalid_file_record")
        require(file_info(root/name,deadline)==record, "backup_file_digest_mismatch")
    policy_for(info,root/POLICY_FILE if POLICY_FILE in names else None)
    return root,manifest


def validate_bundle(root, manifest, api, pico, source, board_id, deadline):
    info=validate_pair(api,pico,source=source,board=board_id,now=utc(manifest["created_at"]),check=deadline.check)
    require(info==manifest["info"], "backup_manifest_does_not_match_database")
    # Detect ordinary file changes during verification, not just a corrupt initial copy.
    for name,record in manifest["files"].items():
        require(file_info(root/name,deadline)==record, "backup_changed_during_verification")


def verify_backup(bundle, *, source, board_id, timeout=120):
    deadline=Deadline(timeout)
    root,manifest=inspect_bundle(bundle,source,board_id,deadline)
    with snapshot(root/API_FILE,deadline) as api, snapshot(root/PICO_FILE,deadline) as pico:
        validate_bundle(root,manifest,api,pico,source,board_id,deadline)
    return summary(manifest)


def restore_backup(bundle, destination, *, source, board_id, preserve_access=False, timeout=120,
                   clock=lambda:datetime.now(timezone.utc)):
    deadline=Deadline(timeout)
    require(type(preserve_access) is bool, "preserve_access_must_be_explicit_boolean")
    root,manifest=inspect_bundle(bundle,source,board_id,deadline)
    require(not Path(destination).resolve().is_relative_to(root.resolve()), "restore_destination_inside_backup")
    now=clock()
    require(now >= utc(manifest["created_at"]), "restore_clock_before_backup")
    with snapshot(root/API_FILE,deadline) as api, snapshot(root/PICO_FILE,deadline) as pico:
        validate_bundle(root,manifest,api,pico,source,board_id,deadline)
        require_space(Path(destination).absolute().parent,api,pico)
        with new_directory(destination) as target:
            copy_database(api,target/API_FILE,deadline)
            copy_database(pico,target/PICO_FILE,deadline)
            policy=policy_for(manifest["info"],root/POLICY_FILE if (root/POLICY_FILE).exists() else None)
            if policy: write_json(target/POLICY_FILE,policy.model_dump())
            with snapshot(target/API_FILE,deadline) as copied_api, snapshot(target/PICO_FILE,deadline) as copied_pico:
                require(validate_pair(copied_api,copied_pico,source=source,board=board_id,
                    now=utc(manifest["created_at"]),check=deadline.check)==manifest["info"], "restored_copy_mismatch")
            restore_id=str(uuid4())
            with closing(sqlite3.connect(target/API_FILE)) as restored:
                with restored:
                    restored.execute("BEGIN IMMEDIATE")
                    restored.execute("DELETE FROM site_access_codes")
                    restored.execute("DELETE FROM push_codes")
                    if not preserve_access:
                        restored.execute("UPDATE site_access_devices SET revoked=1")
                    restored.execute("UPDATE push_devices SET enabled=0,fid=NULL")
                    restored.execute("UPDATE push_outbox SET state='cancelled',lease_until=NULL,lease_id=NULL,error_code='restore_quarantine' WHERE state IN ('pending','inflight')")
                    for key,value in (("restore_review_required","1"),("restore_id",restore_id),
                        ("restore_created_at",now.isoformat()),
                        ("restore_archive_high_water",str(manifest["info"]["acquisition_max_id"])),
                        ("device_push_enabled","0")):
                        restored.execute("INSERT OR REPLACE INTO settings VALUES (?,?)",(key,value))
            with snapshot(target/API_FILE,deadline) as checked_api, snapshot(target/PICO_FILE,deadline) as checked_pico:
                restored_info=validate_pair(checked_api,checked_pico,source=source,board=board_id,now=now,check=deadline.check)
            for name in (API_FILE,PICO_FILE):
                with (target/name).open("r+b") as file: os.fsync(file.fileno())
            report={"format":"agro-site-restore","version":1,"restore_id":restore_id,"bundle_id":manifest["bundle_id"],
                "restored_at":now.isoformat(),"access_preserved":preserve_access,"push_review_required":True,"info":restored_info}
            write_json(target/REPORT,report)
            sync_directory(target)
            return {key:report[key] for key in ("restore_id","bundle_id","access_preserved","push_review_required")}


def approve_restore(api_database, pico_database, *, source, board_id, restore_id, policy_file=None,
                    timeout=120, clock=lambda:datetime.now(timezone.utc)):
    deadline=Deadline(timeout)
    api_path,pico_path=regular(api_database),regular(pico_database)
    require(not api_path.samefile(pico_path), "api_and_acquisition_must_differ")
    require(not (api_path.parent/MANIFEST).exists() and not (pico_path.parent/MANIFEST).exists(), "cannot_approve_backup_bundle")
    # Do the expensive full scan with read-only snapshots; do not block live API writers for minutes.
    with snapshot(api_path,deadline) as checked_api, snapshot(pico_path,deadline) as checked_pico:
        now=clock()
        checked=validate_pair(checked_api,checked_pico,source=source,board=board_id,now=now,check=deadline.check)
        policy_for(checked,policy_file)
    with closing(sqlite3.connect(api_path.as_uri()+"?mode=rw",uri=True,timeout=1)) as api:
        api.execute("PRAGMA trusted_schema=OFF")
        api.set_progress_handler(deadline.interrupted,10000)
        with api:
            api.execute("BEGIN IMMEDIATE")
            with snapshot(pico_path,deadline) as pico:
                info,_=metadata(api,pico,source,board_id)
                require(all(info[key] == checked[key] for key in ("source","board_id","archive_id","site_id","policy_id")), "restore_identity_changed_during_review")
                settings=dict(api.execute("SELECT name,value FROM settings"))
                require(restore_pending(api) and settings.get("restore_id")==canonical_uuid(restore_id), "restore_review_identity_mismatch")
                last=pico.execute("SELECT id,received_at FROM frames ORDER BY id DESC LIMIT 1").fetchone()
                now=clock()
                high=settings.get("restore_archive_high_water","")
                require(high.isascii() and high.isdigit() and str(int(high))==high, "invalid_restore_high_water")
                require(last is not None and info["cursor"] == last[0] and "pico_received" in settings
                    and last[0] > int(high) and utc(last[1]) >= utc(settings["restore_created_at"])
                    and utc(settings["pico_received"]) == utc(last[1])
                    and timedelta(0) <= now-utc(last[1]) <= timedelta(seconds=15), "fresh_caught_up_receiver_required")
                deadline.check()
                api.execute("UPDATE settings SET value='0' WHERE name='restore_review_required'")
                api.execute("INSERT OR REPLACE INTO settings VALUES ('restore_approved_at',?)",(now.isoformat(),))
    return {"restore_id":restore_id,"push_review_required":False,"restart_api_required":True}


def summary(manifest):
    return {"bundle_id":manifest["bundle_id"],"source":manifest["info"]["source"],"verified":True,
            "api_cursor":manifest["info"]["cursor"],"acquisition_max_id":manifest["info"]["acquisition_max_id"]}


def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    commands=parser.add_subparsers(dest="command",required=True)
    for name in ("create","verify","restore","approve"):
        command=commands.add_parser(name)
        command.add_argument("--source",choices=("device","fixture"),required=True)
        command.add_argument("--board-id",required=True)
        command.add_argument("--timeout",type=float,default=120)
        if name in ("create","approve"):
            command.add_argument("--api-db",type=Path,required=True)
            command.add_argument("--pico-db",type=Path,required=True)
            command.add_argument("--policy",type=Path)
        else:
            command.add_argument("--bundle",type=Path,required=True)
        if name in ("create","restore"):
            command.add_argument("--destination",type=Path,required=True,help="NEW private directory; existing paths are refused")
        if name=="restore": command.add_argument("--preserve-access",action="store_true",help="Explicitly accept rollback of access/revocations to backup time")
        if name=="approve": command.add_argument("--restore-id",required=True)
    args=parser.parse_args(argv)
    common=dict(source=args.source,board_id=args.board_id,timeout=args.timeout)
    try:
        if args.command=="create": result=create_backup(args.api_db,args.pico_db,args.destination,policy_file=args.policy,**common)
        elif args.command=="verify": result=verify_backup(args.bundle,**common)
        elif args.command=="restore": result=restore_backup(args.bundle,args.destination,preserve_access=args.preserve_access,**common)
        else: result=approve_restore(args.api_db,args.pico_db,restore_id=args.restore_id,policy_file=args.policy,**common)
    except (OSError,sqlite3.Error,ValueError,TypeError,KeyError,OverflowError) as error:
        # Never echo DB payloads, FIDs, credentials, policy bodies or a provider response.
        reason=str(error) if isinstance(error,BackupError) else "destination_exists" if isinstance(error,FileExistsError) else "invalid_data_or_io_failure"
        print(json.dumps({"ok":False,"error":"backup_operation_failed","kind":type(error).__name__,"reason":reason}))
        return 1
    print(json.dumps({"ok":True,**result}))
    return 0


if __name__=="__main__":
    raise SystemExit(main())
