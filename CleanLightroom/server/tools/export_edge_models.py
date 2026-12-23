#!/usr/bin/env python3
"""
Clean-Room ONNX Exporter for TEED (Tiny & Efficient Edge Detector)
and LDC (Lightweight Dense CNN for Edge Detection, modelB4).

Reads pretrained PyTorch checkpoints directly from:
  - C:\\Users\\Siddhu\\Downloads\\Models\\TEED-main.zip (checkpoints/BIPED/7/7_model.pth)
  - C:\\Users\\Siddhu\\Downloads\\Models\\LDC-main.zip  (checkpoints/BIPED/16/16_model.pth)

Exports dynamic-H/W ONNX opset-17 graphs returning fused sigmoid edge probabilities [1, 1, H, W]
into CleanLightroom/hosted_ai_models/ and verifies PyTorch vs ONNX Runtime parity (< 1e-4 max diff).
"""
from __future__ import annotations

import hashlib
import importlib.util
import pathlib
import sys
import tempfile
import types
import zipfile

import numpy as np
import onnx
import onnxruntime as ort
import torch
import torch.nn as nn

MODELS_DOWNLOAD_DIR = pathlib.Path(r"C:\Users\Siddhu\Downloads\Models")
REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT_DIR = REPO_ROOT / "hosted_ai_models"


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


class FusedSigmoidWrapper(nn.Module):
    """Wraps multi-scale edge detectors so ONNX outputs a single [1, 1, H, W] probability map."""

    def __init__(self, backbone: nn.Module):
        super().__init__()
        self.backbone = backbone

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        outs = self.backbone(x)
        return torch.sigmoid(outs[-1])


def _load_module_from_file(mod_name: str, file_path: pathlib.Path):
    spec = importlib.util.spec_from_file_location(mod_name, str(file_path))
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    sys.modules[mod_name] = mod
    spec.loader.exec_module(mod)
    return mod


def _export_and_verify(
    name: str,
    model: nn.Module,
    ckpt_path: pathlib.Path,
    out_path: pathlib.Path,
    dummy_hw: tuple[int, int] = (352, 352),
) -> tuple[int, str, float]:
    state = torch.load(str(ckpt_path), map_location="cpu", weights_only=False)
    model.load_state_dict(state)
    model.eval()
    wrapped = FusedSigmoidWrapper(model).eval()

    h, w = dummy_hw
    dummy = torch.randn(1, 3, h, w, dtype=torch.float32) * 50.0
    with torch.no_grad():
        pt_out = wrapped(dummy).cpu().numpy()

    out_path.parent.mkdir(parents=True, exist_ok=True)
    torch.onnx.export(
        wrapped,
        dummy,
        str(out_path),
        input_names=["input"],
        output_names=["edge_prob"],
        dynamic_axes={
            "input": {2: "height", 3: "width"},
            "edge_prob": {2: "height", 3: "width"},
        },
        opset_version=17,
        do_constant_folding=True,
        dynamo=False,
    )

    proto = onnx.load(str(out_path))
    onnx.checker.check_model(proto)

    sess = ort.InferenceSession(str(out_path), providers=["CPUExecutionProvider"])
    ort_out = sess.run(["edge_prob"], {"input": dummy.cpu().numpy()})[0]
    max_diff = float(np.max(np.abs(pt_out - ort_out)))
    if max_diff >= 1e-4:
        raise RuntimeError(f"{name}: parity check failed (max_abs_diff={max_diff:.6f})")

    # Also test a second spatial size (dynamic H/W check)
    dummy2 = torch.randn(1, 3, 256, 384, dtype=torch.float32) * 50.0
    ort_out2 = sess.run(["edge_prob"], {"input": dummy2.cpu().numpy()})[0]
    assert ort_out2.shape == (1, 1, 256, 384), f"{name}: bad dynamic shape {ort_out2.shape}"

    size_bytes = out_path.stat().st_size
    digest = sha256_file(out_path)
    print(
        f"[OK] {name}: {out_path.name} | {size_bytes} B ({size_bytes / 1024:.1f} KB) "
        f"| max_abs_diff={max_diff:.2e} | sha256={digest}"
    )
    return size_bytes, digest, max_diff


def export_teed(tmp_dir: pathlib.Path) -> None:
    zip_path = MODELS_DOWNLOAD_DIR / "TEED-main.zip"
    with zipfile.ZipFile(zip_path, "r") as z:
        for member in (
            "TEED-main/ted.py",
            "TEED-main/checkpoints/BIPED/7/7_model.pth",
        ):
            z.extract(member, tmp_dir)

    # Pure-PyTorch ONNX-traceable Smish stub (exact math from TEED-main/utils/AF/Fsmish.py)
    def pure_smish(x: torch.Tensor) -> torch.Tensor:
        return x * torch.tanh(torch.log(1.0 + torch.sigmoid(x)))

    class PureSmish(nn.Module):
        def forward(self, x: torch.Tensor) -> torch.Tensor:
            return pure_smish(x)

    utils_mod = types.ModuleType("utils")
    af_mod = types.ModuleType("utils.AF")
    fsmish_mod = types.ModuleType("utils.AF.Fsmish")
    fsmish_mod.smish = pure_smish
    xsmish_mod = types.ModuleType("utils.AF.Xsmish")
    xsmish_mod.Smish = PureSmish
    imgp_mod = types.ModuleType("utils.img_processing")
    imgp_mod.count_parameters = lambda m: sum(p.numel() for p in m.parameters() if p.requires_grad)

    sys.modules["utils"] = utils_mod
    sys.modules["utils.AF"] = af_mod
    sys.modules["utils.AF.Fsmish"] = fsmish_mod
    sys.modules["utils.AF.Xsmish"] = xsmish_mod
    sys.modules["utils.img_processing"] = imgp_mod

    ted_mod = _load_module_from_file("teed_ted", tmp_dir / "TEED-main" / "ted.py")
    model = ted_mod.TED()
    ckpt = tmp_dir / "TEED-main" / "checkpoints" / "BIPED" / "7" / "7_model.pth"
    _export_and_verify("TEED-BIPED", model, ckpt, OUT_DIR / "teed_biped_fp32.onnx", (352, 352))


def export_ldc(tmp_dir: pathlib.Path) -> None:
    zip_path = MODELS_DOWNLOAD_DIR / "LDC-main.zip"
    with zipfile.ZipFile(zip_path, "r") as z:
        for member in (
            "LDC-main/modelB4.py",
            "LDC-main/checkpoints/BIPED/16/16_model.pth",
        ):
            z.extract(member, tmp_dir)

    ldc_mod = _load_module_from_file("ldc_modelB4", tmp_dir / "LDC-main" / "modelB4.py")
    model = ldc_mod.LDC()
    ckpt = tmp_dir / "LDC-main" / "checkpoints" / "BIPED" / "16" / "16_model.pth"
    _export_and_verify("LDC-BIPED-B4", model, ckpt, OUT_DIR / "ldc_biped_fp32.onnx", (352, 352))


def main() -> None:
    with tempfile.TemporaryDirectory(prefix="studioraw_edge_export_") as td:
        tmp = pathlib.Path(td)
        export_teed(tmp)
        export_ldc(tmp)


if __name__ == "__main__":
    main()
