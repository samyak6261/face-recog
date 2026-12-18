"""
face_service.py — Lightweight Face Recognition Microservice
Runs on port 8000. Called by Spring Boot for:
  POST /extract-embeddings  — registration
  POST /recognize           — live recognition
  GET  /health              — status check
  POST /cache/invalidate    — clear embedding cache
"""

from flask import Flask, request, jsonify
from flask_cors import CORS
import cv2
import numpy as np
from PIL import Image
import io, base64, time, threading
from mtcnn import MTCNN
from deepface import DeepFace
from scipy.spatial.distance import cosine
from collections import Counter
from pymongo import MongoClient
import os
from dotenv import load_dotenv

load_dotenv()

app = Flask(__name__)
CORS(app)

# ── Config ────────────────────────────────────────────────────
MONGODB_URI     = os.getenv("MONGODB_URI", "mongodb+srv://Samyak:8585%40Samyakj@attendancesystem.gl3gsgm.mongodb.net/facerecognition?retryWrites=true&w=majority&appName=AttendanceSystem")
DB_NAME         = os.getenv("DATABASE_NAME", "facerecognition")
THRESHOLD       = float(os.getenv("THRESHOLD", "0.40"))
MIN_CONFIDENCE  = 0.92
MIN_FACE_SIZE   = 60

# ── MongoDB ───────────────────────────────────────────────────
client     = MongoClient(MONGODB_URI)
db         = client[DB_NAME]
students   = db["students"]

# ── Models (load once) ────────────────────────────────────────
print("Loading MTCNN...")
detector = MTCNN()
print("Warming up FaceNet512...")
dummy = np.zeros((160, 160, 3), dtype=np.uint8)
DeepFace.represent(dummy, model_name="Facenet512", detector_backend="skip", enforce_detection=False)
print("Models ready.")

models_ready = True

# ── Embedding Cache ───────────────────────────────────────────
class EmbeddingCache:
    def __init__(self):
        self.cache = None
        self.last_update = 0
        self.ttl = 300
        self.lock = threading.Lock()

    def get(self):
        with self.lock:
            if self.cache is None or time.time() - self.last_update > self.ttl:
                self._refresh()
        return self.cache

    def _refresh(self):
        docs = list(students.find({"embeddings": {"$exists": True, "$ne": None}},
                                  {"studentId": 1, "studentName": 1, "embeddings": 1}))
        self.cache = []
        for s in docs:
            embs = s.get("embeddings", [])
            if embs:
                self.cache.append({
                    "studentId":   s.get("studentId"),
                    "studentName": s.get("studentName"),
                    "embeddings":  [np.array(e, dtype=np.float32) for e in embs]
                })
        self.last_update = time.time()
        print(f"Cache refreshed: {len(self.cache)} students")

    def invalidate(self):
        with self.lock:
            self.cache = None

cache = EmbeddingCache()

# ── Face Processing ───────────────────────────────────────────
def decode_image(b64_str):
    if b64_str.startswith("data:"):
        b64_str = b64_str.split(",", 1)[1]
    img = Image.open(io.BytesIO(base64.b64decode(b64_str))).convert("RGB")
    img.thumbnail((640, 480), Image.Resampling.LANCZOS)
    return np.array(img)

def preprocess_face(face_img):
    face = cv2.resize(face_img, (160, 160))
    lab  = cv2.cvtColor(face, cv2.COLOR_RGB2LAB)
    clahe = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8))
    lab[:, :, 0] = clahe.apply(lab[:, :, 0])
    return cv2.cvtColor(lab, cv2.COLOR_LAB2RGB)

def detect_faces(rgb):
    faces = []
    for d in detector.detect_faces(rgb):
        if d["confidence"] < MIN_CONFIDENCE:
            continue
        x, y, w, h = d["box"]
        x, y = max(0, x), max(0, y)
        if w < MIN_FACE_SIZE or h < MIN_FACE_SIZE:
            continue
        faces.append({"box": (x, y, w, h), "face": rgb[y:y+h, x:x+w]})
    return faces

def get_embedding(face_img):
    try:
        face_img = preprocess_face(face_img)
        rep = DeepFace.represent(face_img, model_name="Facenet512",
                                 detector_backend="skip", enforce_detection=False)
        return np.array(rep[0]["embedding"], dtype=np.float32)
    except Exception as e:
        print("Embedding error:", e)
        return None

def best_match(query_emb, threshold):
    data = cache.get()
    best, min_d = None, float("inf")
    for student in data:
        for emb in student["embeddings"]:
            d = cosine(query_emb, emb)
            if d < min_d:
                min_d = d
                best = student
    if min_d < threshold:
        return best, min_d
    return None, min_d

# ── Routes ────────────────────────────────────────────────────

@app.route("/health", methods=["GET"])
def health():
    return jsonify({"success": True, "models_ready": models_ready, "threshold": THRESHOLD})

@app.route("/extract-embeddings", methods=["POST"])
def extract_embeddings():
    """Called by Spring Boot during student registration."""
    data   = request.get_json()
    images = data.get("images", [])

    if len(images) != 5:
        return jsonify({"success": False, "error": "Exactly 5 images required"}), 400

    embeddings = []
    for idx, img_b64 in enumerate(images):
        try:
            rgb = decode_image(img_b64)
        except Exception:
            return jsonify({"success": False, "error": f"Invalid image at index {idx}"}), 400

        faces = detect_faces(rgb)
        if len(faces) != 1:
            return jsonify({
                "success": False,
                "error": f"Image {idx+1} must have exactly 1 face (found {len(faces)})"
            }), 400

        emb = get_embedding(faces[0]["face"])
        if emb is None:
            return jsonify({"success": False, "error": f"Failed to extract features for image {idx+1}"}), 500

        embeddings.append(emb.tolist())

    # Diversity check
    for i in range(len(embeddings)):
        for j in range(i+1, len(embeddings)):
            if cosine(embeddings[i], embeddings[j]) < 0.05:
                return jsonify({
                    "success": False,
                    "error": "Images too similar — capture from different angles"
                }), 400

    return jsonify({"success": True, "embeddings": embeddings})

@app.route("/recognize", methods=["POST"])
def recognize():
    """Called by Spring Boot for live recognition."""
    data      = request.get_json()
    img_b64   = data.get("image", "")
    threshold = float(data.get("threshold", THRESHOLD))

    try:
        rgb = decode_image(img_b64)
    except Exception:
        return jsonify({"success": False, "error": "Invalid image"}), 400

    faces   = detect_faces(rgb)
    results = []

    for f in faces:
        emb = get_embedding(f["face"])
        if emb is None:
            results.append({"match": None, "box": f["box"], "error": "Embedding failed"})
            continue

        match, dist = best_match(emb, threshold)
        if match:
            results.append({
                "match":      {"user_id": match["studentId"], "name": match["studentName"]},
                "distance":   round(float(dist), 4),
                "confidence": round((1 - dist) * 100, 1),
                "box":        f["box"]
            })
        else:
            results.append({"match": None, "distance": round(float(dist), 4), "box": f["box"]})

    return jsonify({"success": True, "faces": results})

@app.route("/cache/invalidate", methods=["POST"])
def invalidate_cache():
    cache.invalidate()
    return jsonify({"success": True, "message": "Cache invalidated"})

if __name__ == "__main__":
    app.run(host="0.0.0.0", port=8000, debug=False)
