Text detector of Lumen (themes of the Clips section: are there captions on a video).
PP-OCRv6_tiny_det by PaddlePaddle (https://github.com/PaddlePaddle/PaddleOCR), Apache-2.0 — LICENSE-PaddleOCR.txt.
Source: npm @arcships/light-ocr-model-ppocrv6-tiny 0.1.0, bundle/det/inference.onnx
  (sha256 193bab7a04fca699a6c82e6abb5b81bdb28177f0abd4062552b04908dafb19f8, detection model revision 2ba1506c).
Changed: converted to TFLite float32 with onnx2tf, 24.12.2026; checked against the original on 30 frames (difference up to 0.0007).
Input: [1, height, width, 3], sides divisible by 32, BGR, (x / 255 - mean) / std with 0.485 0.456 0.406 / 0.229 0.224 0.225.
Output: [1, height, width, 1], the probability of a text at the point.
