"""Compare frozen baseline and phone candidate on the SAME selected images.

Validation is split into phone (27 presumed late blight, 5 healthy) and
PlantVillage (20 per class); never report their combined score as phone quality.
The tiny six-image holdout is evaluated only with --holdout, once validation
has been recorded. It is NOT an independent-plant or expert-labeled test.

Run from MyDrive/AgroAI in Colab:
  python tomato9_phone_pilot_evaluate_colab.py --phone-root /content/drive/MyDrive/AgroAI/model/photo \
      --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv
"""

import argparse
from collections import Counter
import csv
import json
from pathlib import Path

from tomato9_phone_pilot_colab import (
    BASELINE, BASELINE_SHA256, CLASSES, DATASET, DRIVE,
    sha256, source_path, validate_phone,
)


CANDIDATE_DIR = DRIVE / "runs/tomato9_phone_pilot_v1"
CANDIDATE = CANDIDATE_DIR / "weights/best.pt"
THRESHOLD = 0.90  # The Android policy today; do not tune it on the holdout.


def records_for_evaluation(
    phone_root: Path, phone_manifest: Path, split: str,
) -> dict[str, list[tuple[Path, str]]]:
    phone = validate_phone(phone_manifest, phone_root)
    expected = {"val": {"healthy": 5, "Late_blight": 27},
                "holdout": {"healthy": 3, "Late_blight": 3}}
    selected = [row for row in phone if row["split"] == split]
    if Counter(row["provisional_class"] for row in selected) != expected[split]:
        raise ValueError(f"Unexpected phone {split} counts; check the frozen split")
    records = {
        "phone_" + split: [
            (source_path(phone_root, row["source_relpath"]), row["provisional_class"])
            for row in selected
        ]
    }
    if split == "val":
        pv = []
        for cls in CLASSES:
            paths = sorted((DATASET / "val" / cls).glob("pv_*"))
            if len(paths) != 20:
                raise ValueError(f"Unexpected PlantVillage val count: {cls}={len(paths)}")
            pv.extend((path, cls) for path in paths)
        records["plantvillage_val"] = pv
    return records


def names_of(model) -> list[str]:
    names = model.names
    return [names[index] for index in sorted(names)] if isinstance(names, dict) else list(names)


def predict(model, records: list[tuple[Path, str]]) -> list[dict[str, object]]:
    import numpy as np

    stream = model.predict(
        source=[str(path) for path, _ in records], imgsz=224,
        batch=32, device=0, stream=True, verbose=False,
    )
    rows = []
    for (path, expected), result in zip(records, stream, strict=True):
        probabilities = result.probs.data.detach().cpu().numpy()
        if len(probabilities) != len(CLASSES):
            raise ValueError(f"Unexpected output shape from {path}")
        index = int(np.argmax(probabilities))
        confidence = float(probabilities[index])
        predicted = CLASSES[index]
        decision = "uncertain" if confidence < THRESHOLD else predicted
        rows.append({
            "image_path": str(path), "expected": expected,
            "predicted": predicted, "confidence": confidence, "decision": decision,
            "p_healthy": float(probabilities[CLASSES.index("healthy")]),
            "p_Late_blight": float(probabilities[CLASSES.index("Late_blight")]),
        })
    return rows


def summarize(records: list[dict[str, object]]) -> dict[str, object]:
    by_class = {}
    for cls in sorted({row["expected"] for row in records}):
        subset = [row for row in records if row["expected"] == cls]
        actions = [row for row in subset if row["decision"] not in ("healthy", "uncertain")]
        by_class[cls] = {
            "count": len(subset),
            "top1_correct": sum(row["predicted"] == cls for row in subset),
            "accepted_correct": sum(row["decision"] == cls for row in subset),
            "healthy_result": sum(row["decision"] == "healthy" for row in subset),
            "uncertain": sum(row["decision"] == "uncertain" for row in subset),
            "disease_actions": len(actions),
            "disease_actions_by_name": dict(sorted(Counter(row["decision"] for row in actions).items())),
        }
    return {"count": len(records), "threshold": THRESHOLD, "by_class": by_class}


def save(output: Path, reports: dict[str, dict[str, object]],
         all_predictions: list[dict[str, object]], metadata: dict[str, object]) -> None:
    if output.exists():
        raise FileExistsError(f"Comparison already exists; do not silently reevaluate: {output}")
    output.mkdir()
    (output / "summary.json").write_text(
        json.dumps({**metadata, "reports": reports}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    with (output / "predictions.csv").open("w", encoding="utf-8", newline="") as target:
        writer = csv.DictWriter(target, fieldnames=list(all_predictions[0]))
        writer.writeheader()
        writer.writerows(all_predictions)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phone-root", required=True, type=Path)
    parser.add_argument("--phone-manifest", required=True, type=Path)
    parser.add_argument("--holdout", action="store_true")
    args = parser.parse_args()
    split = "holdout" if args.holdout else "val"
    output = CANDIDATE_DIR / ("phone_pilot_holdout_comparison" if args.holdout else "phone_pilot_val_comparison")
    if output.exists():
        raise FileExistsError(output)
    if sha256(BASELINE) != BASELINE_SHA256:
        raise ValueError("Baseline weights changed")
    if not CANDIDATE.is_file():
        raise FileNotFoundError(CANDIDATE)
    provenance = json.loads((CANDIDATE_DIR / "pilot_provenance.json").read_text(encoding="utf-8"))
    if provenance["phone_manifest_sha256"] != sha256(args.phone_manifest):
        raise ValueError("Candidate was trained with a different phone split")
    candidate_hash = sha256(CANDIDATE)
    if args.holdout:
        validation = CANDIDATE_DIR / "phone_pilot_val_comparison/summary.json"
        previous = json.loads(validation.read_text(encoding="utf-8"))
        if previous["model_sha256"]["candidate"] != candidate_hash:
            raise ValueError("Candidate changed after validation; do not open the holdout")

    sets = records_for_evaluation(args.phone_root, args.phone_manifest, split)
    from ultralytics import YOLO
    import torch

    reports = {}
    all_predictions = []
    for model_name, weights in (("baseline", BASELINE), ("candidate", CANDIDATE)):
        model = YOLO(str(weights))
        if names_of(model) != list(CLASSES):
            raise ValueError(f"Model class order mismatch: {model_name}")
        reports[model_name] = {}
        for set_name, records in sets.items():
            predictions = predict(model, records)
            reports[model_name][set_name] = summarize(predictions)
            all_predictions.extend({"model": model_name, "set": set_name, **row} for row in predictions)
        del model
        torch.cuda.empty_cache()

    save(output, reports, all_predictions, {
        "evaluation_split": split,
        "phone_plant_independent": False,
        "expert_confirmed": False,
        "model_sha256": {"baseline": BASELINE_SHA256, "candidate": candidate_hash},
    })
    print(json.dumps(reports, ensure_ascii=False, indent=2))
    print(f"Report: {output / 'summary.json'}")


if __name__ == "__main__":
    main()
