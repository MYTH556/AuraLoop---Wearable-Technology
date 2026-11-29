"""One-command SIMULATED demo: the first experiment fails, the second helps.

Run from inside the AuraLoopApp folder. All heart rate data here is fake.
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

PORT = 8765  # separate from your normal server
runs_left = 0
BASE = f"http://127.0.0.1:{PORT}"


def call(path, body=None, post=False):
    data = json.dumps(body).encode() if body is not None else (b"" if post else None)
    request = urllib.request.Request(BASE + path, data=data,
                                     headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=10) as response:
        return json.load(response)


def top_causes(probabilities):
    ranked = sorted(probabilities.items(), key=lambda p: p[1], reverse=True)
    return ", ".join(f"{name} {value:.0%}" for name, value in ranked[:3])


def run_demo(user, winner):
    """One run. winner holds the activity the script makes 'work'."""
    start = call("/intake", {"stress_level": 8, "user_id": user})
    print("Starting causes:", top_causes(start["probabilities"]))
    call(f"/session/resting?user_id={user}&hr=70", post=True)
    print("Simulated usual resting HR: 70 bpm")
    call("/session/start", post=True)
    keep_going = "--continue" in sys.argv
    experiments, last_phase, current = 0, None, None
    deadline = time.time() + 900
    next_reading = 0
    while time.time() < deadline:
        status = call("/session")
        phase = status["phase"]
        if phase != last_phase:
            print(f"\n[{time.strftime('%H:%M:%S')}] {phase.upper()}: {status['message']}")
            if phase in ("baseline", "post"):
                print("  (sped up 10x)")
            last_phase = phase
        if phase == "offer_more":
            last = status["history"][-1]
            print(f"  Detector: {last['outcome']} ({last['change_bpm']:+} bpm, "
                  f"needed {last['needed_drop_bpm']} bpm)")
            print("  Choosing 'Try another' (automatic in the demo)")
            call("/session/another", post=True)
            continue
        if phase == "prescribe":
            experiments += 1
            current = status["suggestion"]["session"]
            if winner["name"] is None and experiments == 2:
                winner["name"] = current
            hr = status["hr_check"]
            print(f"  HR now {hr['current_hr']} vs usual {hr['usual_hr']}: {hr['verdict']}")
            print(f"  Suggested: {status['suggestion']['title']} "
                  f"[{status['suggestion']['selection_mode']} mode] (auto-accepted for demo)")
            print(f"  Why: {status['suggestion']['why']}")
            call("/session/accept", post=True)
            continue
        if phase == "result" and keep_going and status["can_continue"]:
            print("  Continuing, to narrow down the cause")
            call("/session/continue", post=True)
            continue
        if phase in ("result", "stopped"):
            return status
        # The script decides the fake outcome: only the "winner" lowers HR.
        lowered = (current is not None and current == winner["name"]
                   and phase in ("activity", "settle", "post"))
        hr = round(random.gauss(74 if lowered else 82, 1))
        if time.time() >= next_reading:  # every 30 app seconds, like the band
            call("/samples", {"timestamp": time.time(), "hr": hr})
            next_reading = time.time() + 3
        time.sleep(0.1)
    sys.exit("The demo took too long.")


def show(status):
    print("\n========== RESULTS (SIMULATED) ==========")
    for loop in status["history"]:
        print(f"Loop {loop['loop']}: {loop['session']}  HR {loop['before_hr']} -> "
              f"{loop['after_hr']} ({loop['change_bpm']:+} bpm)  -> {loop['outcome']}")
        print(f"  needed drop {loop['needed_drop_bpm']} bpm ({loop['threshold_source']}); "
              f"activity trend {loop['activity_slope_bpm_per_min']} bpm/min")
        print("  causes:", top_causes(loop["posterior"]))
    print("Outcome:", status["outcome"])
    print("Cause decision:", status["decision"]["status"])
    print("Can keep testing the cause:", status["can_continue"])
    print("Compared with quiet rest:")
    for row in status["rest_comparisons"]:
        print(f"  {row['session']:<20} {row['verdict']} (rest trials: {row['rest_trials']})")
    print("Personalization:")
    for row in status["personalization"]["scores"]:
        print(f"  {row['session']:<20} helped {row['helped']}/{row['tries']}  "
              f"confidence {row['confidence']:.0%}")
    print("Personalized:", status["personalization"]["personalized"] or "still learning")


def main():
    if not Path("backend/personal.py").exists():
        sys.exit("STOP: run this inside AuraLoopApp, after installing update_aura.py.")
    Path("logs").mkdir(exist_ok=True)
    print("SIMULATED DEMO - fake heart rate data, 10x clock. Takes a few minutes (longer with --learning).")
    print("Press Ctrl+C to cancel.")
    with open("logs/demo_server.log", "w") as log:
        server = subprocess.Popen(
            [sys.executable, "-m", "uvicorn", "backend.main:app", "--app-dir", ".",
             "--port", str(PORT)],
            env={**os.environ, "AURA_FAST": "1"}, stdout=log, stderr=log)
        try:
            for _ in range(60):
                if server.poll() is not None:
                    sys.exit("The server did not start. See logs/demo_server.log")
                try:
                    call("/")
                    break
                except OSError:
                    time.sleep(0.5)
            else:
                sys.exit("The server did not respond. See logs/demo_server.log")
            user = "demo_" + time.strftime("%H%M%S")  # a fresh simulated user
            winner = {"name": None}
            total = 3 if "--learning" in sys.argv else 1
            for number in range(1, total + 1):
                if total > 1:
                    print(f"\n############ RUN {number} of {total} (same user) ############")
                status = run_demo(user, winner)
                global runs_left
                runs_left = total - number
                show(status)
        except KeyboardInterrupt:
            print("\nDemo cancelled.")
        finally:
            server.terminate()
            server.wait(timeout=10)


if __name__ == "__main__":
    main()
