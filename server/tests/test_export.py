"""The export script's control flow. The downloader, torch and the quantizer are replaced: nothing is fetched."""

import importlib.util
from pathlib import Path

import pytest

spec = importlib.util.spec_from_file_location("export_onnx", Path(__file__).parent.parent / "scripts" / "export_onnx.py")
export_onnx = importlib.util.module_from_spec(spec)
spec.loader.exec_module(export_onnx)


@pytest.fixture
def calls(monkeypatch):
    made = []

    def download(url, target):
        made.append(url)
        target.write_bytes(b"ready")

    def export(out):
        made.append("torch")
        (out / "model.onnx").write_bytes(b"exported")

    monkeypatch.setattr(export_onnx, "fetch", download)
    monkeypatch.setattr(export_onnx, "export_with_torch", export)
    monkeypatch.setattr(export_onnx, "quantize", lambda out: made.append("int8"))
    return made


def test_downloads_the_ready_onnx_model(tmp_path, calls):
    assert export_onnx.main(["--out", str(tmp_path)]) == 0
    assert [url.split("/resolve/main/")[1] for url in calls] == ["onnx/model.onnx", "tokenizer.json"]
    assert sorted(p.name for p in tmp_path.iterdir()) == ["model.onnx", "tokenizer.json"]


def test_falls_back_to_torch_when_the_download_fails(tmp_path, calls, monkeypatch):
    def offline(url, target):
        target.write_bytes(b"half a file")
        raise OSError("offline")

    monkeypatch.setattr(export_onnx, "fetch", offline)
    assert export_onnx.main(["--out", str(tmp_path), "--quantize"]) == 0
    assert calls == ["torch", "int8"]
    assert [p.name for p in tmp_path.iterdir()] == ["model.onnx"]


def test_quantize_is_off_by_default(tmp_path, calls):
    export_onnx.main(["--out", str(tmp_path)])
    assert "int8" not in calls
