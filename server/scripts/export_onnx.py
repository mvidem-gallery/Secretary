"""
Puts model.onnx and tokenizer.json of multilingual-e5-small into server/assets/e5-small/. Run once, on a PC.

    python scripts/export_onnx.py [--quantize] [--out DIR]

The ready ONNX model from Hugging Face is downloaded first. If that fails, the model is exported with torch
(`pip install -e .[export]`). --quantize makes an INT8 model; keep it only if PR-AUC drops by less than 1%
(compare two `cli train --no-publish` runs; the full model stays in model_fp32.onnx).
"""

import argparse
import shutil
import sys
import urllib.request
from pathlib import Path

REPOSITORY = "intfloat/multilingual-e5-small"
BASE_URL = f"https://huggingface.co/{REPOSITORY}/resolve/main"
FILES = {"model.onnx": "onnx/model.onnx", "tokenizer.json": "tokenizer.json"}
DEFAULT_OUT = Path(__file__).resolve().parent.parent / "assets" / "e5-small"


def fetch(url: str, target: Path) -> None:
    with urllib.request.urlopen(url, timeout=60) as response, target.open("wb") as stream:
        expected = response.headers.get("Content-Length")
        shutil.copyfileobj(response, stream, 1024 * 1024)
    if expected is not None and target.stat().st_size != int(expected):
        raise OSError(f"incomplete download of {url}")


def download(out: Path) -> None:
    """Files appear under their final names only when both are complete."""
    parts = {name: out / f"{name}.part" for name in FILES}
    try:
        for name, remote in FILES.items():
            print(f"downloading {remote}")
            fetch(f"{BASE_URL}/{remote}", parts[name])
        for name, part in parts.items():
            part.replace(out / name)
    finally:
        for part in parts.values():
            part.unlink(missing_ok=True)


def export_with_torch(out: Path) -> None:
    import torch
    from transformers import AutoModel, AutoTokenizer

    tokenizer = AutoTokenizer.from_pretrained(REPOSITORY)
    model = AutoModel.from_pretrained(REPOSITORY).eval()
    model.config.return_dict = False
    sample = tokenizer(["query: example"], return_tensors="pt")
    names = ["input_ids", "attention_mask"]
    torch.onnx.export(
        model,
        tuple(sample[name] for name in names),
        str(out / "model.onnx"),
        input_names=names,
        output_names=["last_hidden_state"],
        dynamic_axes={name: {0: "batch", 1: "tokens"} for name in [*names, "last_hidden_state"]},
        opset_version=17,
        dynamo=False,
    )
    tokenizer.backend_tokenizer.save(str(out / "tokenizer.json"))


def quantize(out: Path) -> None:
    """Dynamic INT8 quantization. Needs the `onnx` package, which the export extra installs."""
    from onnxruntime.quantization import QuantType, quantize_dynamic

    full = out / "model_fp32.onnx"
    (out / "model.onnx").replace(full)
    quantize_dynamic(full, out / "model.onnx", weight_type=QuantType.QInt8)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--quantize", action="store_true", help="make an INT8 model")
    args = parser.parse_args(argv)
    args.out.mkdir(parents=True, exist_ok=True)
    try:
        download(args.out)
    except OSError as error:
        print(f"download failed ({error}); exporting with torch")
        export_with_torch(args.out)
    if args.quantize:
        quantize(args.out)
    print(f"model written to {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
