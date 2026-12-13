# CSC173 Deep Computer Vision Project Progress Report
**Student:** Jazrel Xandrei Quinlob, 2023-3984
**Date:** December 12, 2026
**Repository:** https://github.com/sealtux/Malsseum-Scan
**Project:** MALSSEUM SCAN: a manhwa difficult-word detector (YOLO11n text-region detection + OCR + CEFR word-level check, running offline on Android)

## 📊 Current Status
| Milestone | Status | Notes |
|---|---|---|
| Dataset Preparation | ✅ Completed | Roboflow manhwa text-region dataset (6 classes) + CEFR-J / Octanove word lists + WordNet definitions |
| Model Training | ✅ Completed | YOLO11n, imgsz 640, 100 epochs |
| Baseline Evaluation | ✅ Completed | Test mAP@0.5 = 0.578 (PyTorch), 0.557 (TFLite export) |
| Model Optimization / Export | ✅ Completed | Exported to LiteRT `best.tflite` (10.2 MB); imgsz 960 experiment tested and rejected |
| Python Prototype | ✅ Completed | `prototype.py` + `words.py` (detect → OCR → difficult-word check) |
| Android App | 🔄 Final testing | Floating scan button, screen capture, highlights, and meaning cards are built; full on-phone test still pending |
| Real-world Evaluation | ⏳ Not Started | Label 30–50 real English manhwa screenshots |

## 1. Dataset Progress
- **Detection dataset:** Roboflow manhwa *system_box* v5 (CC BY 4.0)
- **Total images:** 1,288
- **Train/Val/Test split:** 904/192/192(≈70% / 15% / 15%)
- **Classes (6):** `panel_text`, `sfx_sound`, `speech_bubble`, `system_box`, `thinking_bubble`, `title_text`
  - The app reads 4 of them: `panel_text`, `speech_bubble`, `system_box`, `thinking_bubble` (it skips sound effects and titles)
- **Word-level data:** CEFR-J Vocabulary Profile 1.5 (A1–B2) + Octanove C1/C2 profile (CC BY-SA 4.0)
- **Definitions:** WordNet via NLTK → `definitions.csv` (8,452 words, 534 KB; 238 listed words have no entry)
- **Preprocessing:** letterbox resize to 640×640, normalization to [0, 1], Ultralytics default training augmentations
- **Sample data preview:** ![Dataset Sample](images/dataset_sample.jpg)

## 2. Training Progress
**Training setup:** YOLO11n (COCO-pretrained), imgsz 640, 100 epochs, batch size chosen by AutoBatch (`batch=-1`), optimizer **AdamW** (lr 0.001, momentum 0.9), chosen automatically by Ultralytics (`optimizer=auto`); learning rate decays linearly to 1.99e-05 by the last epoch.

**Training curves:** ![Training Results](images/results.png)
![Confusion Matrix](images/confusion_matrix.png)

**Model comparison (test set, mAP@0.5):**
| Model | mAP@0.5 | Notes |
|---|---|---|
| YOLO11n, imgsz 640 (`best.pt`) | **0.578** | Selected model |
| YOLO11n, imgsz 640 (`best.tflite`) | 0.557 | Exported for Android; small drop from conversion |
| YOLO11n, imgsz 960 | 0.541 | Slower and less accurate, so rejected |

**Current metrics (`best.pt`, test set):**
| Metric | Value |
|---|---|
| mAP@0.5 | 0.578 |
| Precision | 0.717 |
| Recall | 0.534 |

**Per-class mAP@0.5 (classes used by the app):**
| Class | mAP@0.5 |
|---|---|
| speech_bubble | 0.764 |
| thinking_bubble | 0.709 |
| system_box | 0.611 (recall 0.47) |
| panel_text | 0.471 |

**Inference speed:**
| Setup | Time |
|---|---|
| `best.pt`, GPU | 3.9 ms |
| `best.tflite`, laptop CPU | 20.6 ms |
| Android (Galaxy A55, debug build, incl. pre/post-processing) | 327 ms |

## 3. Challenges Encountered & Solutions
| Issue | Status | Resolution |
|---|---|---|
| Higher resolution (imgsz 960) did not help | ✅ Resolved | Tested it; mAP fell to 0.541, so stayed with 640 |
| `panel_text` false positives | ✅ Fixed | Raised its confidence threshold to 0.50 (others stay at 0.25) |
| Duplicate nested boxes | ✅ Fixed | Drop boxes that sit inside another detection after NMS |
| OCR letter mix-ups causing wrong word lookups | ✅ Fixed | Added correction for common OCR confusions in `words.py` |
| LiteRT / Kotlin metadata version build error | ✅ Fixed | Added `-Xskip-metadata-version-check` compiler option |
| Low recall on `system_box` (0.47) | ⏳ Ongoing | Documented as a limitation; more labeled data would help |
| Word-list coverage gaps (e.g. *insolent, siege, ominous* not flagged) | ⏳ Planned | Flag unknown long words as "possibly difficult"; strip affixes before lookup |
| Highlight alignment vs. status bar on device | ⏳ Testing | Check on the phone during final test |
| Apps with `FLAG_SECURE` return black screen captures | ⏳ Known limitation | Android blocks capture of those apps; will document |

## 4. Next Steps (Before Final Submission)
- [ ] Install the latest Android build and test the full flow on a real manhwa page
- [ ] Fix any on-device issues (highlight alignment, tap handling)
- [ ] Optional speed-ups: GPU delegate, float16 model, release build
- [ ] Improve word coverage in `words.py` (unknown long words, affix stripping)
- [ ] Label 30–50 real English manhwa screenshots for a real-world test
- [ ] Record 5-min demo video
- [ ] Write the complete README.md with results, screenshots (start screen, highlights, meaning card) and credits (YOLO11/Ultralytics AGPL-3.0, Roboflow dataset, CEFR-J, Octanove, WordNet, ML Kit, LiteRT, EasyOCR)