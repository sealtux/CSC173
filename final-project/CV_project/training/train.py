"""Fine-tune YOLO11n on the Roboflow manhwa text-region dataset.

Same settings as the CLI command that was actually used:
    yolo detect train data=data.yaml model=yolo11n.pt imgsz=640 epochs=100 batch=-1 device=0
Run from the training/ folder with the venv active:  python train.py
"""
from ultralytics import YOLO

model = YOLO("yolo11n.pt")  # COCO-pretrained weights (downloaded automatically)
model.train(data="datasets/images/data.yaml", epochs=100, imgsz=640, batch=-1, device=0)
model.export(format="tflite")  # best.tflite for the Android app
