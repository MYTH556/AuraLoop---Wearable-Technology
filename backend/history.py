"""Past scored tests for each profile, and the profile summary shown in the app."""
import json
import os
import time
from pathlib import Path

from backend import personal, resting
from backend.sessions import SESSIONS

KEEP = 100  # past tests kept per profile


def path():
    name = "history_fast.json" if os.environ.get("AURA_FAST") == "1" else "history.json"
    return Path("data") / name


def load():
    file = path()
    return json.loads(file.read_text()) if file.exists() else {}


def series(before, activity, after):
    """The real readings of one test: seconds from the start of 'before'."""
    points = []
    for phase, recording in (("before", before), ("activity", activity),
                             ("after", after)):
        if recording is None or recording.started is None or before is None:
            continue
        offset = recording.started - before.started
        points += [{"t": round(offset + t, 1), "hr": hr, "phase": phase}
                   for t, hr in recording.readings]
    return points


def add(user, situation, entry, points=()):
    data = load()
    kept = ("session", "before_hr", "after_hr", "change_bpm", "outcome")
    row = {"time": time.time(), "situation": situation,
           **{key: entry[key] for key in kept}, "series": list(points)}
    data[user] = (data.get(user, []) + [row])[-KEEP:]
    file = path()
    file.parent.mkdir(exist_ok=True)
    temp = file.with_suffix(".tmp")
    temp.write_text(json.dumps(data, indent=2))
    temp.replace(file)


def profile(user):
    """Scores include all saved results; 'recent' starts when this was installed."""
    situations = []
    tests = helped = 0
    for situation, stats in personal.load().get(user, {}).items():
        rows = []
        for session, (successes, failures) in stats.items():
            tests += successes + failures
            helped += successes
            rows.append({"session": session, "helped": successes,
                         "tries": successes + failures,
                         "confidence": round(personal.confidence(successes, failures), 2)})
        rows.sort(key=lambda r: (r["confidence"], r["tries"]), reverse=True)
        best = personal.personalized(stats, [n for n in SESSIONS if n in stats])
        situations.append({"situation": situation, "scores": rows, "top": best})
    saved = load().get(user, [])
    successes = [row for row in saved if row["outcome"] == "drop"][-10:][::-1]
    return {"successes": successes,
            "user": user, "usual_hr": resting.usual(user), "tests": tests,
            "helped": helped, "situations": situations,
            "recent": saved[-20:][::-1]}
