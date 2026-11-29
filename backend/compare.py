"""Step 6: compare an experiment with quiet rest of the same length.

A comparison is evidence of a pattern, not proof of cause.
"""
import json
import os
from itertools import combinations
from pathlib import Path
from statistics import mean

MIN_TRIALS = 3        # of each kind
MIN_ADVANTAGE_BPM = 3.0
MAX_P = 0.05


def path():
    name = "trials_fast.json" if os.environ.get("AURA_FAST") == "1" else "trials.json"
    return Path("data") / name


def load():
    file = path()
    return json.loads(file.read_text()) if file.exists() else {}


def trials(user, situation, session):
    found = load().get(user, {}).get(situation, {}).get(session, {})
    return {"experiment": found.get("experiment", []), "rest": found.get("rest", [])}


def record(user, situation, session, kind, drop_bpm, start_hr):
    """kind is 'experiment' or 'rest'. A positive drop means HR went down."""
    data = load()
    entry = (data.setdefault(user, {}).setdefault(situation, {})
             .setdefault(session, {}))
    entry.setdefault(kind, []).append({"drop": drop_bpm, "start_hr": start_hr})
    file = path()
    file.parent.mkdir(exist_ok=True)
    temp = file.with_suffix(".tmp")
    temp.write_text(json.dumps(data, indent=2))
    temp.replace(file)


def p_value(experiment, rest):
    """Exact one-sided permutation test on the latest (up to 10) trials of each."""
    experiment, rest = experiment[-10:], rest[-10:]
    values = experiment + rest
    observed = mean(experiment) - mean(rest)
    hits = total = 0
    for chosen in combinations(range(len(values)), len(experiment)):
        a = sum(values[i] for i in chosen)
        diff = a / len(experiment) - (sum(values) - a) / len(rest)
        hits += diff >= observed - 1e-9
        total += 1
    return hits / total


def assess(user, situation, session):
    found = trials(user, situation, session)
    a = [t["drop"] for t in found["experiment"]][-10:]
    b = [t["drop"] for t in found["rest"]][-10:]
    result = {"session": session, "experiment_trials": len(a), "rest_trials": len(b),
              "advantage_bpm": None, "verdict": "not_established"}
    if a and b:
        result["advantage_bpm"] = round(mean(a) - mean(b), 1)
    if (min(len(a), len(b)) >= MIN_TRIALS
            and result["advantage_bpm"] >= MIN_ADVANTAGE_BPM
            and p_value(a, b) <= MAX_P):
        result["verdict"] = "better_than_rest"
    return result
