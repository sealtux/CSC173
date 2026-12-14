# MALSSEUM SCAN: On-Device Difficult-Word Detection for English Manhwa Using YOLO11n and OCR
**CSC173 Intelligent Systems Final Project**  
*Mindanao State University - Iligan Institute of Technology*  
**Student:** Jazrel Xandrei Quinlob, 2023-3984  
**Semester:** AY 2026-2027 Sem 1  
[![Python](https://img.shields.io/badge/Python-3.10+-blue)](https://python.org) [![PyTorch](https://img.shields.io/badge/PyTorch-2.x-orange)](https://pytorch.org) [![Ultralytics](https://img.shields.io/badge/YOLO11n-Ultralytics-purple)](https://docs.ultralytics.com) [![Android](https://img.shields.io/badge/Android-8.0+-green)](https://developer.android.com) [![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF)](https://kotlinlang.org)

## Abstract
Many Filipino readers enjoy manhwa (Korean webcomics) in English translation, but unfamiliar vocabulary in speech bubbles and game-style "system" boxes can interrupt reading, and looking words up manually breaks immersion. MALSSEUM SCAN (말씀, a respectful Korean word for "words") is an Android overlay app that finds difficult English words directly on the reader's screen. When the user taps a floating SCAN button, the app captures the current page, detects text regions with a YOLO11n model, reads the words inside them with on-device OCR, and highlights every word whose CEFR level is above the reader's chosen level (A1–C1). Tapping a highlighted word shows its WordNet definition. The detector was fine-tuned from COCO-pretrained YOLO11n weights on a public Roboflow manhwa dataset of 1,288 images labelled with six text-region classes (speech bubble, system box, thinking bubble, panel text, sound effect, title). The fine-tuned model reached **0.578 mAP@0.5** on the test set (precision 0.717, recall 0.534), with speech bubbles at 0.764 mAP@0.5. After conversion to LiteRT (TensorFlow Lite), the model is 10.2 MB, keeps 0.557 mAP@0.5, and detects text regions on a Galaxy A55 in about 327 ms per page, fully offline. The main contributions are (1) a text-region detector for manhwa pages, (2) a pipeline that links detection, OCR and CEFR word levels into a reading aid, and (3) a working offline Android app that runs on top of any reader app.

## Table of Contents
- [Introduction](#introduction)
- [Related Work](#related-work)
- [Methodology](#methodology)
- [Experiments & Results](#experiments--results)
- [Discussion](#discussion)
- [Ethical Considerations](#ethical-considerations)
- [Conclusion](#conclusion)
- [Installation](#installation)
- [References](#references)

## Introduction
### Problem Statement
Manhwa and webtoons are widely read in the Philippines, mostly in English translation. For many readers English is a second language, so pages often contain words above their vocabulary level (for example *formidable*, *adversary*, *tyrant*). Looking each one up means leaving the reader app, typing the word into a dictionary, and coming back, which breaks the flow of reading. Existing dictionary apps cannot see text inside comic images, and generic OCR reads everything on the screen, including sound effects and titles, without knowing which words a learner actually finds hard.

This project treats the problem as a computer vision task: first **find where the readable text is** on a comic page, then read and check only those regions. This turns reading manhwa into vocabulary practice without leaving the story.

### Objectives
- **Objective 1:** Fine-tune a lightweight object detector to locate manhwa text regions (speech bubbles, system boxes, thinking bubbles, panel text), targeting at least 0.50 mAP@0.5 on the test set. *Achieved: 0.578.*
- **Objective 2:** Combine detection with OCR and CEFR vocabulary levels so that only words above the reader's chosen level are flagged, with a definition available on tap.
- **Objective 3:** Deploy the whole pipeline on an Android phone that works fully offline on top of any reader app, with detection under one second per page. *Achieved: about 327 ms on a Galaxy A55 (debug build).*

![Problem Demo](CV_project/training/results/test3/result.jpg)  
*Prototype output: detected text regions on a manhwa page, with difficult words flagged for a B1 reader.*

## Related Work
- **Real-time object detection.** YOLO frames detection as a single regression from image to boxes and classes, which makes it fast enough for interactive use [1]. YOLO11 [2] is the current Ultralytics version, with an improved backbone and an anchor-free head; its nano model (YOLO11n) is small enough for phones. Starting from COCO-pretrained weights [3] lets a small dataset benefit from general visual features.
- **Detection in comics.** The Manga109 dataset [4] made it possible to train detectors for comic elements, and Ogawa et al. [5] showed that standard detectors can locate frames, faces, characters and text in Japanese manga. Those works focus on black-and-white, right-to-left manga. Manhwa pages are full-colour, vertically scrolling, and often contain game-style "system" boxes that manga datasets do not include.
- **Word difficulty.** Complex word identification predicts which words a non-native reader will find hard [6]. CEFR-based word lists such as CEFR-J [7] and the Octanove C1/C2 profile [8] assign each English word a level from A1 to C2, and WordNet [9] provides short definitions.
- **Gap.** We found no tool that combines comic text-region detection with learner-level word difficulty. MALSSEUM SCAN detects manhwa-specific text classes (including system boxes), skips sound effects and titles, and flags words relative to the individual reader's level, entirely on the phone.

## Methodology
### Dataset
- **Source:** Roboflow Universe, *manhwa-system_box* v5 (workspace: manhwadev), CC BY 4.0. 1,288 English manhwa pages labelled with 6 classes: `panel_text`, `sfx_sound`, `speech_bubble`, `system_box`, `thinking_bubble`, `title_text`. The app uses 4 of them and ignores sound effects and titles.
- **Split:** 904 / 192 / 192 train/val/test (about 70/15/15), as provided by the Roboflow export.
- **Preprocessing:** letterbox resize to 640×640, pixel values scaled to [0, 1], and Ultralytics' default training augmentations (mosaic, HSV colour jitter, horizontal flip, scaling and translation).
- **Word data:** CEFR-J Vocabulary Profile 1.5 (A1–B2) [7] and Octanove C1/C2 Vocabulary Profile [8]; definitions extracted from WordNet [9] with NLTK into `definitions.csv` (8,452 words).

![Dataset Sample](images/dataset_sample.jpg)  
*Validation images with ground-truth labels.*

### Architecture
![Model Diagram](images/architecture.png)

The system has two stages: the detector is trained in Python, then exported and bundled into the Android app, which runs the full pipeline on the phone.

- **Backbone:** YOLO11n backbone (convolutional stem with C3k2 blocks, an SPPF block and a C2PSA attention block), initialized from COCO-pretrained weights.
- **Neck:** feature pyramid / path-aggregation neck that combines features at three scales, so both small system-box text and large speech bubbles are found.
- **Head:** anchor-free, decoupled YOLO detection head predicting boxes and 6 class scores (output tensor 10 × 8400 at 640×640).
- **Post-processing (app):** confidence threshold 0.25 (0.50 for `panel_text`, which had more false positives), non-maximum suppression, and removal of boxes nested inside another detection.
- **OCR:** Google ML Kit bundled text recognition on each detected region, upscaled ×2 for small text (EasyOCR in the Python prototype).
- **Word check:** each word is normalized (common OCR letter mix-ups are corrected), looked up in the CEFR lists, and flagged if its level is above the reader's selected level.

| Parameter | Value |
|-----------|-------|
| Model | YOLO11n (COCO-pretrained) |
| Image Size | 640 × 640 |
| Batch Size | AutoBatch (`batch=-1`, chosen from GPU memory) |
| Optimizer | AdamW (chosen by Ultralytics `optimizer=auto`) |
| Learning Rate | 0.001 initial, linear decay to 1.99e-05 |
| Momentum | 0.9 |
| Epochs | 100 |
| Frozen Layers | None (full fine-tuning) |

### Training Code Snippet
```python
# train.py excerpt
from ultralytics import YOLO

model = YOLO("yolo11n.pt")  # COCO-pretrained weights
model.train(data="datasets/images/data.yaml", epochs=100, imgsz=640, batch=-1)
model.export(format="tflite")  # best.tflite for the Android app
```

## Experiments & Results
### Metrics
All values are on the held-out test set (192 images).

| Model | mAP@0.5 | Precision | Recall | Inference Time (ms) |
|-------|---------|-----------|--------|---------------------|
| YOLO11n, imgsz 960 | 0.541 | – | – | – |
| **Ours: YOLO11n, imgsz 640 (`best.pt`)** | **0.578** | **0.717** | **0.534** | **3.9 (GPU)** |
| Ours exported (`best.tflite`, LiteRT) | 0.557 | – | – | 20.6 (laptop CPU) / 327 (Galaxy A55*) |

\*Phone time includes letterboxing, inference and post-processing in a debug build.

**Per-class mAP@0.5 (classes used by the app):**

| Class | mAP@0.5 |
|-------|---------|
| speech_bubble | 0.764 |
| thinking_bubble | 0.709 |
| system_box | 0.611 (recall 0.47) |
| panel_text | 0.471 |

![Training Curve](images/results.png)

![Confusion Matrix](images/confusion_matrix.png)

### Demo
![Detection Demo](CV_project/demo/detection.gif)  
[Video: [CSC173_Quinlob_Final.mp4](CV_project/demo/CSC173_Quinlob_Final.mp4)]

## Discussion
- **Strengths:**
  - Speech bubbles and thinking bubbles, which hold most of the dialogue, are detected reliably (0.764 and 0.709 mAP@0.5).
  - The whole pipeline runs offline on a mid-range phone, so no screenshots leave the device, and it works on top of any reader app.
  - Flagging words against the reader's own CEFR level means beginners and advanced readers see different highlights for the same page.
- **Limitations:**
  - `system_box` recall is only 0.47, so some game-style status windows are missed; `panel_text` (narration on the artwork) is the hardest class at 0.471 mAP@0.5.
  - Word-list coverage is incomplete: words missing from the CEFR lists (e.g. *insolent*, *siege*, *ominous*) are not flagged.
  - Reader apps that block screenshots (`FLAG_SECURE`) return black frames, so the app cannot scan them.
  - Stylized fonts can cause OCR errors, which then lead to missed or wrong lookups.
- **Insights:**
  - Increasing the input size to 960 did not help (0.541 vs 0.578 mAP@0.5) and was slower, so 640 was kept.
  - Converting to LiteRT cost only about 0.02 mAP@0.5 while making on-device inference possible.
  - Simple post-processing mattered: a higher threshold for `panel_text` and dropping nested boxes removed many duplicate or false regions without retraining.

## Ethical Considerations
- **Bias:** The training pages come from one public Roboflow dataset with particular art styles and translation groups, so other styles may be detected less well. The CEFR-J list was built for Japanese learners of English, so its levels may not exactly match what Filipino readers find difficult.
- **Privacy:** All processing happens on the phone. The screen is captured only when the user taps SCAN, and no images or words are stored or sent anywhere.
- **Copyright:** Manhwa pages belong to their creators and publishers. The app only reads what is already on the user's screen; pages shown in this report and the demo are used for educational demonstration only.
- **Misuse:** The screen-capture permission could be misused if the code were repurposed to record other apps; the app keeps capture tap-only, shows a persistent notification while active, and does not save frames.

## Conclusion
MALSSEUM SCAN shows that a small fine-tuned detector can turn manhwa reading into vocabulary practice. YOLO11n fine-tuned on 1,288 manhwa pages reached 0.578 mAP@0.5, and the exported 10.2 MB LiteRT model runs the detect → OCR → CEFR-check pipeline fully offline on an Android phone in well under a second.

Future directions:
1. **Real-world evaluation:** label 30–50 screenshots from popular reader apps to measure end-to-end accuracy (detection + OCR + word flags) outside the dataset.
2. **Better system-box and panel-text detection:** collect and label more examples of these classes, and try a larger model (YOLO11s) or GPU/float16 inference on the phone.
3. **Smarter word difficulty:** handle words missing from the CEFR lists (affix stripping, frequency-based guesses) and let users mark words as known.

## Installation
1. **Clone the repo:**
   ```bash
   git clone https://github.com/sealtux/CSC173.git
   cd CSC173/final-project/CV_project
   ```
2. **Python side (training and prototype):**
   ```bash
   python3 -m venv .venv
   source .venv/bin/activate
   pip install -r training/requirements.txt
   cd training
   ```
   - Trained weights are included: `CV_project/training/models/train/weights/best.pt` and `best.tflite`.
   - To retrain, download the dataset from Roboflow ([manhwa-system_box v5](https://universe.roboflow.com/manhwadev/manhwa-system_box/dataset/5)) in YOLO format into `CV_project/training/datasets/images/`, then run the training snippet above.
   - The CEFR-J and Octanove word lists go in `CV_project/training/datasets/words/`; run `python make_definitions.py` to build `definitions.csv`.
   - Run the prototype on a test image with `prototype.py` (see the top of the file for usage).
3. **Android app:**
   - Open the `CV_project/android/` folder in Android Studio and press **Run**. Requires Android 8.0+ (API 26).
   - The model, word lists and definitions are already bundled in `CV_project/android/app/src/main/assets/`.
   - On first launch, allow "Display over other apps" and screen capture, choose your reading level, tap **START SCANNING**, open your reader app, and tap the floating **SCAN** button.

**CV_project/training/requirements.txt:**
```
ultralytics
torch>=2.0
opencv-python
easyocr
nltk
```

## References
[1] J. Redmon, S. Divvala, R. Girshick, and A. Farhadi, "You Only Look Once: Unified, Real-Time Object Detection," in *Proc. IEEE CVPR*, 2016.  
[2] G. Jocher and J. Qiu, "Ultralytics YOLO11," Ultralytics, 2024. https://github.com/ultralytics/ultralytics  
[3] T.-Y. Lin et al., "Microsoft COCO: Common Objects in Context," in *Proc. ECCV*, 2014.  
[4] K. Aizawa et al., "Building a Manga Dataset 'Manga109' with Annotations for Multimedia Applications," *IEEE MultiMedia*, vol. 27, no. 2, 2020.  
[5] T. Ogawa, A. Otsubo, R. Narita, Y. Matsui, T. Yamasaki, and K. Aizawa, "Object Detection for Comics using Manga109 Annotations," arXiv:1803.08670, 2018.  
[6] S. M. Yimam et al., "A Report on the Complex Word Identification Shared Task 2018," in *Proc. BEA Workshop*, 2018.  
[7] Y. Tono (ed.), *CEFR-J Wordlist*, Version 1.5, Tokyo University of Foreign Studies.  
[8] Octanove Labs, *Octanove Vocabulary Profile C1/C2*, Version 1.0 (CC BY-SA 4.0).  
[9] G. A. Miller, "WordNet: A Lexical Database for English," *Communications of the ACM*, vol. 38, no. 11, 1995.  
[10] manhwadev, "manhwa-system_box Dataset," v5, Roboflow Universe, CC BY 4.0. https://universe.roboflow.com/manhwadev/manhwa-system_box/dataset/5  

