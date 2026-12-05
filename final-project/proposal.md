# CSC173 Deep Computer Vision Project Proposal

**Student:** Jazrel Xandrei R. Quinlob, 2023-3984
**Date:** 5 December 2026

## 1. Project Title

**MALSSEUM SCAN: A Manhwa Difficult Words Detector Using YOLO11n Text-Region Detection and On-Device OCR on Android**

## 2. Problem Statement

Many English learners read English-translated manhwa (Korean comics) for enjoyment. When a speech bubble contains a word above their level, they must either skip it and lose meaning or leave the reader app, type the word into a dictionary, and return, which breaks the reading flow. The text is part of the image, so it cannot be selected or copied, and full-page translators translate everything instead of pointing out the specific words a learner does not know. This project will develop **MALSSEUM SCAN** (말씀, a respectful Korean word for "words" or "speech"), an offline Android overlay app. When the reader taps a floating button, the app will capture the current page, detect text regions with a fine-tuned **YOLO11n** object detector, read the words with on-device OCR, and highlight English words whose CEFR level is above the reader's chosen level. Tapping a highlighted word will show its meaning. The project is a reading aid for English-language manhwa only. It will not translate pages, and it will not judge whether a word is difficult for a specific person beyond the CEFR level they select.

## 3. Objectives

- Fine-tune a **YOLO11n** object-detection model to locate manhwa text regions: speech bubbles, thought bubbles, system boxes, and panel (narration) text.
- Evaluate the detector on a held-out test split using **mAP50** as the main metric, together with mAP50-95, precision, and recall, reported overall and per class.
- Extract the words in each detected region, with a bounding box for each word, using **Google ML Kit Text Recognition** running fully on the phone.
- Flag words whose CEFR level is above the reader's selected level (**A1 to C1**) using the **CEFR-J Vocabulary Profile 1.5** and the **Octanove Vocabulary Profile C1/C2**, and show a short **WordNet** definition when a highlighted word is tapped.
- Deliver the system as a floating overlay that works on top of any manhwa reader app, runs **fully offline**, and can be shared as an APK.
- Measure end-to-end performance on a separate set of 30-50 real English manhwa screenshots: detection quality, OCR word accuracy, difficult-word flagging precision and recall against manual labels, and scan time on a mid-range phone (Samsung Galaxy A55).
- Compare a 640 px input size with a larger 960 px input size. The project will keep 640 px unless 960 px improves validation mAP50 by at least 0.02; this is a predeclared decision rule, not an expected result stated as fact.

## 4. Dataset Plan

- **Detection dataset:** [*manhwa system_box* (version 5)](https://universe.roboflow.com/manhwadev/manhwa-system_box) on Roboflow Universe, a bounding-box dataset of manhwa pages released under CC BY 4.0. Some pages are not in English; this is acceptable because YOLO learns where text regions are, not what they say, and a speech bubble has the same shape in any language.
- **Size and split:** 430 original pages, expanded to **1,287 images** with Roboflow augmentation (3 outputs per page: horizontal flip, brightness ±15%, slight blur). The images will be split **by page** into training, validation, and test sets of about **70 / 15 / 15** (about 900 training, 192 validation, and about 195 test images), so augmented copies of the same page always stay in the same split. The test split will not be used for any training or tuning decision.
- **Classes:** six labelled text classes:

  - `0 = panel_text` (narration and captions) - used by the app
  - `1 = sfx_sound` (sound effects) - detected but skipped
  - `2 = speech_bubble` - used by the app
  - `3 = system_box` (game-style status windows) - used by the app
  - `4 = thinking_bubble` - used by the app
  - `5 = title_text` - detected but skipped

  Sound effects and titles will be skipped because they are stylised artwork rather than dialogue a learner reads for meaning.
- **Word-level data:**

  - **CEFR-J Vocabulary Profile 1.5:** English words tagged A1-B2 with part of speech (Tono Laboratory, Tokyo University of Foreign Studies).
  - **Octanove Vocabulary Profile C1/C2 1.0:** extends coverage to C1 and C2 words (CC BY-SA 4.0).
  - **WordNet:** short definitions for the meaning card, extracted with NLTK and matched to the CEFR part of speech where possible.
- **Real-world test set:** 30-50 screenshots of English manhwa taken on the phone, labelled by hand with text-region boxes and the list of words that should be flagged at a fixed reader level (B1). This set will only be used for the final evaluation.
- **Preprocessing:** Export the dataset in YOLO format, keep the original files, check label quality on a sample of images, and resize inputs to 640 × 640 with letterboxing (aspect ratio kept, empty space padded). Ultralytics' built-in training augmentations (scaling, colour changes, mosaic) will be applied on top, to training images only.
- **Citation and license:** The project will cite the Roboflow dataset, CEFR-J, Octanove, and WordNet, and will keep CC BY 4.0 and CC BY-SA 4.0 attribution for all derived files and figures.

## 5. Technical Approach

- **Pipeline sketch:**

  ```text
  Tap SCAN button ─> capture screen (MediaProjection)
                          │
                          v
         resize to 640 × 640 (letterbox) ─> YOLO11n (TFLite) ─> text-region boxes
                                                                     │
                                                                     v
                     crop each region from the full-size screenshot, upscale ×2
                                                                     │
                                                                     v
                        Google ML Kit OCR ─> words + a box for each word
                                                                     │
                                                                     v
               CEFR-J / Octanove lookup vs reader level ─> difficult words
                                                                     │
                                                                     v
              yellow highlights on screen ─> tap a word ─> WordNet meaning card
  ```
- **Detector:** **YOLO11n** (Ultralytics), the nano variant of YOLO11, chosen because it detects all regions in a single pass, is small enough to run on a phone (2.6M parameters), and can be exported to TensorFlow Lite. It will start from COCO-pretrained weights and be fine-tuned on the manhwa dataset (transfer learning).
- **Training:** Ultralytics Python package, 640 px input, about 100 epochs, default SGD/AdamW optimizer selection, and early stopping on validation performance. The checkpoint with the best validation score (`best.pt`) will be kept. Hyperparameters will be recorded and not changed after looking at test results.
- **Inference settings:** The confidence threshold and non-maximum suppression (NMS) threshold will be tuned on the validation split using the F1-confidence curve, then kept fixed. Boxes nested inside larger boxes of the same text will be dropped to avoid reading text twice.
- **Deployment:** Export `best.pt` to TensorFlow Lite (LiteRT) and bundle it in the Android app. The app will be written in Kotlin in Android Studio and will use a foreground service with MediaProjection for screen capture and a system overlay for the floating button and highlights.
- **OCR:** Google ML Kit Text Recognition (bundled model, so it works offline from first launch). Each detected region will be cropped from the full-resolution screenshot and enlarged about 2× before OCR, because small manhwa text is read more reliably at a larger size. A Python prototype using EasyOCR will be built first to test the pipeline on a laptop.
- **Difficult-word check:** Clean each OCR word (lowercase, strip punctuation, fix common OCR letter mix-ups), look up its CEFR level, and flag it if the level is above the reader's selected level. The level will be chosen in the app and saved on the phone.
- **Evaluation:**

  - Detection: mAP50 (main), mAP50-95, precision, and recall on the test split, overall and per class
  - OCR: word-level accuracy on the real-world screenshot set
  - Difficult-word flagging: precision and recall against the hand-labelled word lists
  - Speed: detection time and full scan time per page on the Galaxy A55
  - Qualitative screenshots showing correct highlights, missed bubbles, and false detections
- **Error analysis:** Inspect misses and false detections by class (for example, system boxes vs speech bubbles), OCR mistakes on stylised or very small fonts, and words that were missed because they are not in the word lists or appear in inflected forms. The app detects words above a CEFR level; it does not measure whether an individual reader actually knows a word.
- **Framework:** Python, Ultralytics, PyTorch, OpenCV, NLTK, and Matplotlib for training and prototyping; Kotlin, LiteRT (TensorFlow Lite), and Google ML Kit for the Android app.
- **Hardware:** Training on a local GPU or Google Colab. Testing on a Samsung Galaxy A55 Android phone.

## 6. Expected Challenges & Mitigations

- **Challenge: The dataset is small compared with general detection benchmarks.**
  **Mitigation:** Start from COCO-pretrained weights, use standard augmentation, and keep the test split separate so the reported score is honest.
- **Challenge: Some classes have fewer examples or look similar (for example, system boxes, narration boxes, and speech bubbles).**
  **Mitigation:** Report per-class precision, recall, and mAP50 instead of a single overall number, and inspect confused classes in the error analysis.
- **Challenge: Manhwa fonts are stylised and often small, which causes OCR errors.**
  **Mitigation:** Crop each region from the full-resolution screenshot, upscale it before OCR, and correct only common OCR letter mix-ups rather than guessing words.
- **Challenge: The word lists do not cover every word, and inflected forms (for example, "surrendered") may not match the base form.**
  **Mitigation:** Add simple suffix stripping to match base forms, report uncovered words as a limitation, and avoid claiming that every difficult word will be found.
- **Challenge: Running detection and OCR on a phone may be slow.**
  **Mitigation:** Use the nano model, a 640 px input, and on-device TFLite and ML Kit; measure scan time on a mid-range phone and report it.
- **Challenge: Some reader apps block screen capture, which returns a black image.**
  **Mitigation:** Detect blank captures, show a clear message to the user, and list this as a limitation.
- **Challenge: Highlights are drawn at fixed screen positions, so they no longer line up if the page scrolls.**
  **Mitigation:** Freeze the page while highlights are shown and clear them with a close button.
- **Challenge: Licenses of the tools and data must be respected when sharing the APK.**
  **Mitigation:** Credit Ultralytics YOLO11 (AGPL-3.0), the Roboflow dataset (CC BY 4.0), CEFR-J and Octanove (CC BY-SA 4.0), WordNet, LiteRT, and ML Kit in the report and the app.

## References

Aliyar, M., & Peters, E. (2022). Incidental acquisition of Italian words from comic books. *Reading in a Foreign Language, 34*(2), 349-377. http://hdl.handle.net/10125/67429

Dubray, D., & Laubrock, J. (2019). Deep CNN-based speech balloon detection and segmentation for comic books. *2019 International Conference on Document Analysis and Recognition (ICDAR)*. https://arxiv.org/abs/1902.08137

Google. (n.d.). *Text recognition v2 | ML Kit*. Google for Developers. https://developers.google.com/ml-kit/vision/text-recognition/v2

Hinami, R., Ishiwatari, S., Yasuda, K., & Matsui, Y. (2021). Towards fully automated manga translation. *Proceedings of the AAAI Conference on Artificial Intelligence*. https://arxiv.org/abs/2012.14271

Jocher, G., & Qiu, J. (2024). *Ultralytics YOLO11* (Version 11.0.0) [Computer software]. https://github.com/ultralytics/ultralytics

Khanam, R., & Hussain, M. (2024). *YOLOv11: An overview of the key architectural enhancements*. arXiv. https://arxiv.org/abs/2410.17725

Miller, G. A. (1995). WordNet: A lexical database for English. *Communications of the ACM, 38*(11), 39-41.

Ogawa, T., Otsubo, A., Narita, R., Matsui, Y., Yamasaki, T., & Aizawa, K. (2018). *Object detection for comics using Manga109 annotations*. arXiv. https://arxiv.org/abs/1803.08670

Open Language Profiles. (n.d.). *CEFR-J Vocabulary Profile (ver. 1.5) and Octanove Vocabulary Profile C1/C2 (ver. 1.0)* [Dataset]. https://github.com/openlanguageprofiles/olp-en-cefrj

manhwadev. (n.d.). *manhwa system_box* (Version 5) [Dataset]. Roboflow Universe. https://universe.roboflow.com/manhwadev/manhwa-system_box