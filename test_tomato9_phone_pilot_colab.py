"""Check that phone and PlantVillage evaluation images never enter pilot train."""

from contextlib import ExitStack
import csv
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import tomato9_phone_pilot_colab as pilot
import tomato9_phone_pilot_export_colab as exporter
import tomato9_phone_pilot_quantize_colab as quantizer
from tomato9_phone_pilot_evaluate_colab import summarize


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def write_rows(path: Path, rows: list[dict[str, str]]) -> None:
    with path.open("w", encoding="utf-8", newline="") as target:
        writer = csv.DictWriter(target, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


class PilotPreparationTest(unittest.TestCase):
    def setUp(self) -> None:
        # Locally use the workspace-approved temporary folder; CI can use its own.
        preferred = Path(tempfile.gettempdir()) / "opencode"
        self.temp = tempfile.TemporaryDirectory(dir=preferred if preferred.is_dir() else None)
        self.addCleanup(self.temp.cleanup)
        root = Path(self.temp.name)
        self.pv = root / "pv"
        self.phone = root / "phone"
        self.dataset = root / "dataset"
        self.pv_manifest = root / "pv.csv"
        self.phone_manifest = root / "phone.csv"
        self.baseline = root / "best.pt"
        write(self.baseline, b"baseline-fixture")

        pv_rows = []
        for split in ("train", "val", "test"):
            for cls in pilot.CLASSES:
                data = f"pv/{split}/{cls}".encode()
                relpath = f"{split}/{cls}/reference.jpg"
                write(self.pv / relpath, data)
                pv_rows.append({
                    "split": split, "class_name": cls,
                    "sha256": digest(data), "output_relpath": relpath,
                })
        write_rows(self.pv_manifest, pv_rows)

        phone_rows = []
        for split, stamp in (("train", "20260927_110001"), ("val", "20260927_130001"), ("holdout", "20260925_130001")):
            for cls, folder in (("healthy", "healthy_camera"), ("Late_blight", "late_bight_camera")):
                relative = f"{folder}/IMG_{stamp}.jpg"
                data = f"phone/{split}/{cls}".encode()
                write(self.phone / relative, data)
                phone_rows.append({
                    "source_relpath": relative, "sha256": digest(data),
                    "provisional_class": cls, "capture_day": stamp[:8],
                    "plant_group": "", "session_group": f"{folder}/{stamp[:8]}/{stamp[9:11]}",
                    "split": split,
                })
        write_rows(self.phone_manifest, phone_rows)

        self.patches = ExitStack()
        self.addCleanup(self.patches.close)
        for name, value in {
            "PV_ROOT": self.pv,
            "PV_MANIFEST": self.pv_manifest,
            "PV_MANIFEST_SHA256": pilot.sha256(self.pv_manifest),
            "BASELINE": self.baseline,
            "BASELINE_SHA256": pilot.sha256(self.baseline),
            "DATASET": self.dataset,
            "REPLAY_TRAIN_PER_CLASS": 1,
            "REPLAY_VAL_PER_CLASS": 1,
            "HEALTHY_REPLICAS": 2,
        }.items():
            self.patches.enter_context(patch.object(pilot, name, value))

    def test_prepare_never_copies_phone_holdout_or_plantvillage_test(self) -> None:
        config = pilot.prepare(self.phone, self.phone_manifest)
        self.assertEqual(config["phone_holdout_count"], 2)
        self.assertFalse(config["phone_holdout_used"])
        content = [path.read_bytes() for path in self.dataset.rglob("*.jpg")]
        self.assertEqual(len(content), 18 + 2 + 1 + 1 + 1)
        self.assertFalse(any(b"holdout" in data or b"pv/test" in data for data in content))
        self.assertEqual(config["counts"]["train/healthy/phone"], 2)

    def test_phone_train_matching_plantvillage_test_fails_before_copy(self) -> None:
        test_image = self.pv / "test" / "healthy" / "reference.jpg"
        phone_train = self.phone / "healthy_camera" / "IMG_20260927_110001.jpg"
        write(phone_train, test_image.read_bytes())
        rows = pilot.read_csv(self.phone_manifest)
        for row in rows:
            if row["source_relpath"] == "healthy_camera/IMG_20260927_110001.jpg":
                row["sha256"] = pilot.sha256(phone_train)
        write_rows(self.phone_manifest, rows)
        with self.assertRaisesRegex(ValueError, "duplicates PlantVillage val/test"):
            pilot.prepare(self.phone, self.phone_manifest)
        self.assertFalse(self.dataset.exists())

    def test_calibration_selects_only_unique_train_images(self) -> None:
        pilot.prepare(self.phone, self.phone_manifest)
        with (patch.object(quantizer, "DATASET", self.dataset),
              patch.object(quantizer, "PV_REPLAY_PER_CLASS", 1),
              patch.object(quantizer, "PV_CALIBRATION_PER_CLASS", 1),
              patch.object(quantizer, "PHONE_HEALTHY_CALIBRATION", 1),
              patch.object(quantizer, "PHONE_LATE_CALIBRATION", 1)):
            records = quantizer.calibration_records(self.phone, self.phone_manifest)
        self.assertEqual(len(records), 11)  # Nine PV classes + two phone train photos.
        self.assertEqual(len({pilot.sha256(path) for path, _, _ in records}), 11)
        self.assertFalse(any(b"val" in path.read_bytes() or b"holdout" in path.read_bytes()
                             for path, _, _ in records))


class PilotReportTest(unittest.TestCase):
    def test_phone_false_disease_actions_and_uncertainty_are_counted_separately(self) -> None:
        rows = [
            {"expected": "healthy", "predicted": "Late_blight", "decision": "Late_blight"},
            {"expected": "healthy", "predicted": "healthy", "decision": "healthy"},
            {"expected": "healthy", "predicted": "Early_blight", "decision": "uncertain"},
            {"expected": "Late_blight", "predicted": "Late_blight", "decision": "Late_blight"},
        ]
        by_class = summarize(rows)["by_class"]
        self.assertEqual(by_class["healthy"]["count"], 3)
        self.assertEqual(by_class["healthy"]["disease_actions"], 1)
        self.assertEqual(by_class["healthy"]["disease_actions_by_name"], {"Late_blight": 1})
        self.assertEqual(by_class["healthy"]["uncertain"], 1)
        self.assertEqual(by_class["Late_blight"]["accepted_correct"], 1)


class PilotExportTest(unittest.TestCase):
    def test_existing_complete_export_is_reused_without_overwriting_files(self) -> None:
        preferred = Path(tempfile.gettempdir()) / "opencode"
        with tempfile.TemporaryDirectory(dir=preferred if preferred.is_dir() else None) as directory:
            root = Path(directory)
            onnx_file = root / "export/candidate.onnx"
            contract_file = root / "export/contract.json"
            inputs_file = root / "export/references.npz"
            write(onnx_file, b"existing export")
            write(inputs_file, b"existing reference tensors")
            write(contract_file, json.dumps({
                "source_best_pt_sha256": "frozen-pt-hash",
                "onnx_sha256": digest(b"existing export"),
                "classes": list(pilot.CLASSES),
                "reference_inputs_file": inputs_file.name,
            }).encode())
            with (patch.object(exporter, "EXPORT", root / "export"),
                  patch.object(exporter, "ONNX_FILE", onnx_file),
                  patch.object(exporter, "CONTRACT", contract_file),
                  patch.object(exporter, "REFERENCE_INPUTS", inputs_file)):
                self.assertTrue(exporter.already_exported("frozen-pt-hash"))
                self.assertEqual(onnx_file.read_bytes(), b"existing export")
                with self.assertRaisesRegex(ValueError, "does not match"):
                    exporter.already_exported("new-pt-hash")

    def test_export_refuses_weights_changed_after_holdout(self) -> None:
        preferred = Path(tempfile.gettempdir()) / "opencode"
        with tempfile.TemporaryDirectory(dir=preferred if preferred.is_dir() else None) as directory:
            run = Path(directory) / "run"
            weights = run / "weights/best.pt"
            manifest = run / "phone_pilot_split.csv"
            write(weights, b"frozen candidate")
            write(manifest, b"frozen split")
            (run / "pilot_provenance.json").write_text(
                json.dumps({"phone_manifest_sha256": digest(b"frozen split")}), encoding="utf-8",
            )
            for folder in ("phone_pilot_val_comparison", "phone_pilot_holdout_comparison"):
                path = run / folder / "summary.json"
                write(path, json.dumps({"model_sha256": {"candidate": digest(b"frozen candidate")}}).encode())
            with patch.object(exporter, "RUN", run), patch.object(exporter, "WEIGHTS", weights):
                self.assertEqual(exporter.frozen_candidate_sha(manifest), digest(b"frozen candidate"))
                write(weights, b"retrained after holdout")
                with self.assertRaisesRegex(ValueError, "changed since"):
                    exporter.frozen_candidate_sha(manifest)


if __name__ == "__main__":
    unittest.main()
