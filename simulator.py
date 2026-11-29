import json
import random
import sys
import time
import urllib.request

URL = "http://127.0.0.1:8000/samples"
CENTER = float(sys.argv[1]) if len(sys.argv) > 1 else 76

print(f"Sending FAKE readings around {CENTER} bpm. Press Ctrl+C to stop.")

try:
    while True:
        sample = {"timestamp": time.time(), "hr": round(random.gauss(CENTER, 2))}
        request = urllib.request.Request(
            URL,
            data=json.dumps(sample).encode(),
            headers={"Content-Type": "application/json"},
        )
        try:
            with urllib.request.urlopen(request, timeout=5) as response:
                print(sample, "->", response.status)
        except OSError as error:
            print("Could not send:", error)
        time.sleep(1)
except KeyboardInterrupt:
    print("Simulator stopped.")
