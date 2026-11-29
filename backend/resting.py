"""Each user's usual resting HR, used to decide whether HR is elevated now."""
import json
import os
from pathlib import Path
from statistics import median

# Prototype assumptions, not medical limits for any individual.
ELEVATED_BPM = 10     # this far above usual resting HR counts as elevated
VERY_HIGH_BPM = 120   # at or above this while sitting still, stop the session
KEEP = 5              # the usual value is the median of the latest entries


def path():
    name = "resting_fast.json" if os.environ.get("AURA_FAST") == "1" else "resting.json"
    return Path("data") / name


def load():
    file = path()
    return json.loads(file.read_text()) if file.exists() else {}


def usual(user):
    values = load().get(user)
    return round(median(values), 1) if values else None


def variability_path():
    return path().with_name("variability_" + path().name)


def spread(user):
    """Usual minute-to-minute resting variation, or None if never measured."""
    file = variability_path()
    values = (json.loads(file.read_text()) if file.exists() else {}).get(user)
    return round(median(values), 2) if values else None


def add_spread(user, value):
    file = variability_path()
    data = json.loads(file.read_text()) if file.exists() else {}
    data[user] = (data.get(user, []) + [value])[-KEEP:]
    file.parent.mkdir(exist_ok=True)
    file.write_text(json.dumps(data, indent=2))


def add(user, hr):
    data = load()
    data[user] = (data.get(user, []) + [hr])[-KEEP:]
    file = path()
    file.parent.mkdir(exist_ok=True)
    temp = file.with_suffix(".tmp")
    temp.write_text(json.dumps(data, indent=2))
    temp.replace(file)


def check(user, hr):
    """'very_high', 'elevated' or 'usual'."""
    if hr >= VERY_HIGH_BPM:
        return "very_high"
    return "elevated" if hr - usual(user) >= ELEVATED_BPM else "usual"
