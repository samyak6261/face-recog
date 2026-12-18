"""
start.py — One-click launcher
Starts:
  1. Python face service  (port 8000)
  2. Spring Boot backend  (port 5000)
  3. Next.js frontend     (port 3000)
Press Ctrl+C to stop all.
"""

import subprocess, sys, os, time, signal, threading, shutil

ROOT         = os.path.dirname(os.path.abspath(__file__))
FRONTEND_DIR = os.path.join(ROOT, "frontend")
BACKEND_DIR  = os.path.join(ROOT, "springboot")   # Spring Boot project
FACE_SVC     = os.path.join(ROOT, "face_service.py")

CYAN   = "\033[96m"
GREEN  = "\033[92m"
YELLOW = "\033[93m"
RED    = "\033[91m"
RESET  = "\033[0m"
BOLD   = "\033[1m"

def log(tag, colour, msg):
    print(f"{colour}{BOLD}[{tag}]{RESET} {msg}")

def stream(proc, tag, colour):
    for line in iter(proc.stdout.readline, b""):
        text = line.decode("utf-8", errors="replace").rstrip()
        if text:
            print(f"{colour}[{tag}]{RESET} {text}")

def check_tools():
    ok = True
    # Java
    if not shutil.which("java"):
        log("SETUP", RED, "Java not found. Install Java 17: https://adoptium.net")
        ok = False
    # Maven
    if not shutil.which("mvn"):
        log("SETUP", RED, "Maven not found. Install: sudo dnf install maven -y")
        ok = False
    # Node
    if not shutil.which("node"):
        log("SETUP", RED, "Node.js not found. Install from https://nodejs.org")
        ok = False
    # Python face service deps
    try:
        import flask, deepface, mtcnn, pymongo
    except ImportError as e:
        log("SETUP", RED, f"Missing Python package: {e.name}")
        log("SETUP", YELLOW, "Run: python3.12 -m pip install -r requirements.txt")
        ok = False
    return ok

def ensure_frontend_deps():
    nm = os.path.join(FRONTEND_DIR, "node_modules")
    if not os.path.exists(nm):
        log("SETUP", YELLOW, "Running npm install...")
        subprocess.run(["npm", "install"], cwd=FRONTEND_DIR,
                       shell=(sys.platform == "win32"))
        log("SETUP", GREEN, "npm install complete")

def main():
    print(f"\n{BOLD}{CYAN}{'='*50}")
    print("   Attendance System — One Click Launcher")
    print(f"{'='*50}{RESET}\n")

    if not check_tools():
        sys.exit(1)

    ensure_frontend_deps()

    processes = []

    # 1 — Face service (Python, port 8000)
    log("FACE", GREEN, "Starting face service on http://localhost:8000 ...")
    python_exe = "python3.12"
    face_proc = subprocess.Popen(
        [python_exe, FACE_SVC],
        cwd=ROOT,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        env={**os.environ, "PYTHONUNBUFFERED": "1"}
    )
    processes.append(face_proc)
    threading.Thread(target=stream, args=(face_proc, "FACE   ", GREEN), daemon=True).start()

    # Wait for models to load (first time downloads weights ~90MB)
    log("FACE", YELLOW, "Waiting for face models to load (may take 60s on first run)...")
    time.sleep(10)

    # 2 — Spring Boot backend (port 5000)
    log("BACKEND", CYAN, "Starting Spring Boot on http://localhost:5000 ...")
    mvn_cmd = ["mvn", "spring-boot:run"]
    backend_proc = subprocess.Popen(
        mvn_cmd,
        cwd=BACKEND_DIR,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        shell=(sys.platform == "win32")
    )
    processes.append(backend_proc)
    threading.Thread(target=stream, args=(backend_proc, "BACKEND", CYAN), daemon=True).start()

    # Give Spring Boot time to start
    time.sleep(15)

    # 3 — Next.js frontend (port 3000)
    log("FRONTEND", YELLOW, "Starting Next.js on http://localhost:3000 ...")
    frontend_proc = subprocess.Popen(
        ["npm", "run", "dev"],
        cwd=FRONTEND_DIR,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        shell=(sys.platform == "win32")
    )
    processes.append(frontend_proc)
    threading.Thread(target=stream, args=(frontend_proc, "FRONTEND", YELLOW), daemon=True).start()

    print(f"\n{BOLD}{GREEN}All services running!{RESET}")
    print(f"  Frontend    →  {YELLOW}http://localhost:3000{RESET}")
    print(f"  Backend     →  {CYAN}http://localhost:5000{RESET}")
    print(f"  Face Svc    →  {GREEN}http://localhost:8000{RESET}")
    print(f"\n  {RED}Press Ctrl+C to stop everything{RESET}\n")

    def shutdown(sig=None, frame=None):
        print(f"\n{YELLOW}Shutting down all services...{RESET}")
        for p in processes:
            try:
                if sys.platform == "win32":
                    p.terminate()
                else:
                    os.killpg(os.getpgid(p.pid), signal.SIGTERM)
            except Exception:
                try:
                    p.terminate()
                except Exception:
                    pass
        log("DONE", YELLOW, "All stopped.")
        sys.exit(0)

    signal.signal(signal.SIGINT, shutdown)
    signal.signal(signal.SIGTERM, shutdown)

    while True:
        time.sleep(1)
        for p in processes:
            if p.poll() is not None:
                log("ERROR", RED, f"A process crashed (code {p.returncode}). Shutting down.")
                shutdown()

if __name__ == "__main__":
    main()
