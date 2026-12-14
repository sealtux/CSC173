"""
Manhwa Hard-Word Detector — Phase 3 prototype (steps a–d)

  a. Detect:    YOLO finds text regions, per-class filter, crop each region
  b. OCR:       EasyOCR reads the text inside each crop
  c. Words:     CEFR-J check flags words above the reader's level (words.py)
  d. Highlight: result.jpg — red boxes on regions with hard words + word list

Usage (run from the project folder; words.py must be in the same folder):
    python prototype.py path/to/screenshot.jpg
    python prototype.py path/to/screenshot.jpg --level B2

Output:
    prototype_out/result.jpg         reader's view: hard-word regions in red + list
    prototype_out/annotated.jpg      screenshot with all numbered boxes (debugging)
    prototype_out/crops/NN_class.png each text region as OCR saw it
    terminal                         one line per region: class, confidence, text
"""
import argparse
from pathlib import Path

import cv2
import easyocr
from ultralytics import YOLO

from words import LEVELS, WordChecker, format_hard

# ---------- settings ----------
MODEL_PATH = "models/train/weights/best.pt"   # chosen 640 model
BASE_CONF = 0.25                # default confidence threshold
CLASS_CONF = {0: 0.50}          # stricter threshold for panel_text (many false alarms)
KEEP_CLASSES = {0, 2, 3, 4}     # panel_text, speech_bubble, system_box, thinking_bubble
                                # (skips 1 sfx_sound and 5 title_text)
PAD = 6                         # extra pixels around each crop so letters aren't cut off
OCR_SCALE = 2                   # enlarge crops before OCR — helps with small text
NESTED_THRESHOLD = 0.8          # drop a box if ≥80% of it lies inside a bigger box

# box colours per class (OpenCV uses BGR order)
COLORS = {0: (0, 165, 255), 2: (117, 158, 29), 3: (221, 119, 127), 4: (126, 83, 212)}
HARD_COLOR = (40, 40, 220)      # red: regions that contain hard words (result.jpg)
PANEL_WIDTH = 420               # width of the hard-word list beside the page


def detect(model, image_path):
    """Step a: run YOLO, keep only the classes/confidences we want, in reading order."""
    result = model.predict(image_path, conf=BASE_CONF, verbose=False)[0]
    regions = []
    for xyxy, cls, conf in zip(result.boxes.xyxy.tolist(),
                               result.boxes.cls.tolist(),
                               result.boxes.conf.tolist()):
        cls = int(cls)
        if cls not in KEEP_CLASSES:
            continue
        if conf < CLASS_CONF.get(cls, BASE_CONF):
            continue
        regions.append({
            "cls": cls,
            "name": model.names[cls],
            "conf": conf,
            "box": [int(v) for v in xyxy],   # x1, y1, x2, y2 in original-image pixels
        })
    regions = drop_nested(regions)
    # manhwa is read top to bottom, then left to right
    regions.sort(key=lambda r: (r["box"][1], r["box"][0]))
    return result.orig_img, regions


def area(box):
    x1, y1, x2, y2 = box
    return max(0, x2 - x1) * max(0, y2 - y1)


def inside_ratio(inner, outer):
    """How much of `inner` lies inside `outer` (0 = none, 1 = completely)."""
    x1, y1 = max(inner[0], outer[0]), max(inner[1], outer[1])
    x2, y2 = min(inner[2], outer[2]), min(inner[3], outer[3])
    return area([x1, y1, x2, y2]) / max(1, area(inner))


def drop_nested(regions, threshold=NESTED_THRESHOLD):
    """Remove boxes that sit (almost) entirely inside a bigger kept box,
    e.g. panel_text lines inside a system_box — so no text is read twice."""
    regions = sorted(regions, key=lambda r: area(r["box"]), reverse=True)  # biggest first
    kept = []
    for r in regions:
        if any(inside_ratio(r["box"], k["box"]) >= threshold for k in kept):
            continue
        kept.append(r)
    return kept


def crop(img, box):
    """Cut one region out of the screenshot (with padding) and enlarge it for OCR."""
    h, w = img.shape[:2]
    x1, y1, x2, y2 = box
    x1, y1 = max(0, x1 - PAD), max(0, y1 - PAD)
    x2, y2 = min(w, x2 + PAD), min(h, y2 + PAD)
    region = img[y1:y2, x1:x2]
    return cv2.resize(region, None, fx=OCR_SCALE, fy=OCR_SCALE,
                      interpolation=cv2.INTER_CUBIC)


def read_text(reader, crop_img):
    """Step b: OCR one crop. paragraph=True joins lines in reading order."""
    lines = reader.readtext(crop_img, detail=0, paragraph=True)
    return " ".join(lines).strip()


def main():
    ap = argparse.ArgumentParser(description="Detect text regions and read them")
    ap.add_argument("image", help="path to a manhwa screenshot")
    ap.add_argument("--model", default=MODEL_PATH)
    ap.add_argument("--out", default="prototype_out")
    ap.add_argument("--level", default="B1", choices=LEVELS[:-1],
                    help="reader's CEFR level; words above it are flagged (default B1)")
    args = ap.parse_args()

    out = Path(args.out)
    (out / "crops").mkdir(parents=True, exist_ok=True)

    model = YOLO(args.model)
    reader = easyocr.Reader(["en"], gpu=True)   # first run downloads OCR weights
    checker = WordChecker()                     # loads CEFR-J + Octanove word lists

    img, regions = detect(model, args.image)
    annotated = img.copy()
    print(f"\nFound {len(regions)} text regions\n")

    for i, r in enumerate(regions, 1):
        c = crop(img, r["box"])
        cv2.imwrite(str(out / "crops" / f"{i:02d}_{r['name']}.png"), c)
        r["text"] = read_text(reader, c)                         # step b
        r["hard"] = checker.hard_words(r["text"], args.level)    # step c

        x1, y1, x2, y2 = r["box"]
        cv2.rectangle(annotated, (x1, y1), (x2, y2), COLORS[r["cls"]], 2)
        cv2.putText(annotated, str(i), (x1 + 4, y1 + 22),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.7, COLORS[r["cls"]], 2)

        print(f"[{i:02d}] {r['name']:16} {r['conf']:.2f}  {r['text'] or '(no text read)'}")
        print(f"     hard words (above {args.level}): {format_hard(r['hard'])}\n")

    cv2.imwrite(str(out / "annotated.jpg"), annotated)
    result = draw_result(img, regions, args.level)               # step d
    cv2.imwrite(str(out / "result.jpg"), result)

    n_hard = sum(len(r["hard"]) for r in regions)
    print(f"Saved {out / 'result.jpg'}  ({n_hard} hard words in "
          f"{sum(1 for r in regions if r['hard'])} of {len(regions)} regions)")
    print(f"Also: {out / 'annotated.jpg'} (all boxes) and {len(regions)} crops in {out / 'crops'}")
    return regions


def draw_result(img, regions, level):
    """Step d: the reader's view. Regions with hard words get a thick red box,
    the rest a thin grey one; a side panel lists each region's hard words."""
    font = cv2.FONT_HERSHEY_SIMPLEX
    h, w = img.shape[:2]
    page = img.copy()

    for i, r in enumerate(regions, 1):
        x1, y1, x2, y2 = r["box"]
        if r["hard"]:
            cv2.rectangle(page, (x1, y1), (x2, y2), HARD_COLOR, 4)
            label = f" {i} "
            (tw, th), _ = cv2.getTextSize(label, font, 0.7, 2)
            cv2.rectangle(page, (x1, y1), (x1 + tw, y1 + th + 10), HARD_COLOR, -1)
            cv2.putText(page, label, (x1, y1 + th + 4), font, 0.7, (255, 255, 255), 2)
        else:
            cv2.rectangle(page, (x1, y1), (x2, y2), (160, 160, 160), 1)

    # side panel text: (text, colour, scale, thickness)
    lines = [(f"Reader level: {level}", (40, 40, 40), 0.75, 2), ("", None, 0, 0)]
    for i, r in enumerate(regions, 1):
        if not r["hard"]:
            continue
        lines.append((f"[{i}] {r['name']}", HARD_COLOR, 0.65, 2))
        for hw in r["hard"]:
            text = f"  {hw['word']}  ({hw['level']})"
            if hw["how"] == "ocr-fixed":
                text += f"  read as {hw['read']}"
            lines.append((text, (40, 40, 40), 0.6, 1))
        lines.append(("", None, 0, 0))
    if len(lines) == 2:
        lines.append(("No hard words on this page", (40, 40, 40), 0.6, 1))

    line_h, margin = 30, 24
    panel_h = max(h, margin * 2 + line_h * len(lines))
    canvas = cv2.copyMakeBorder(page, 0, panel_h - h, 0, PANEL_WIDTH,
                                cv2.BORDER_CONSTANT, value=(255, 255, 255))
    y = margin + 10
    for text, color, scale, thick in lines:
        if text:
            cv2.putText(canvas, text, (w + margin, y), font, scale, color, thick, cv2.LINE_AA)
        y += line_h
    return canvas


if __name__ == "__main__":
    main()