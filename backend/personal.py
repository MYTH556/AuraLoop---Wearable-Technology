"""Learns which experiment tends to be followed by a lower HR for each user.

Beta-Bernoulli scores. Three ways of choosing:
  best      a proven activity (enough tries and confidence)
  confirm   retry something that has helped more often than not
  learning  Thompson Sampling
"""
import json
import os
import random
from pathlib import Path

MIN_TRIES = 2            # starting values, not tested ones
BEST_CONFIDENCE = 0.70   # 2 of 2 gives 75%
EXPLORE_RATE = 0.10      # in best mode, sometimes check the alternatives

# A new user's first pick, based on the main complaint. These are assumptions.
FIRST_PICK = {
    "stress": "paced_breathing",
    "mental_tiredness": "music",
    "tension": "pmr",
    "surroundings": "change_environment",
    "thirst": "hydration",
}

# Intake answer -> situation name. Ties go to the first one listed.
SITUATIONS = {
    "stress_level": "stress",
    "mind_tired_level": "mental_tiredness",
    "muscle_tension_level": "tension",
    "thirst_level": "thirst",
    "environment_discomfort_level": "surroundings",
}


def situation_from(intake):
    best = max(SITUATIONS, key=lambda f: intake.get(f) or 0)
    return SITUATIONS[best] if intake.get(best) else "general"


def path():
    # Fast demo results are kept apart from normal results.
    name = "profiles_fast.json" if os.environ.get("AURA_FAST") == "1" else "profiles.json"
    return Path("data") / name


def load():
    file = path()
    return json.loads(file.read_text()) if file.exists() else {}


def counts(user, situation):
    """{session: [successes, failures]}"""
    return load().get(user, {}).get(situation, {})


def record(user, situation, session, helped):
    data = load()
    entry = (data.setdefault(user, {}).setdefault(situation, {})
             .setdefault(session, [0, 0]))
    entry[0 if helped else 1] += 1
    file = path()
    file.parent.mkdir(exist_ok=True)
    temp = file.with_suffix(".tmp")
    temp.write_text(json.dumps(data, indent=2))
    temp.replace(file)  # avoids leaving a half-written file


def confidence(successes, failures):
    return (successes + 1) / (successes + failures + 2)


def sample(stats, available, rng):
    """Thompson Sampling: one random draw each; the highest wins."""
    def draw(name):
        successes, failures = stats.get(name, [0, 0])
        return rng.betavariate(successes + 1, failures + 1)
    return max(available, key=draw)


def rank_key(stats, name):
    """Higher confidence first; ties go to the one with more tries."""
    counts_ = stats.get(name, [0, 0])
    return confidence(*counts_), sum(counts_)


def qualifies(stats, name):
    counts_ = stats.get(name, [0, 0])
    return sum(counts_) >= MIN_TRIES and confidence(*counts_) >= BEST_CONFIDENCE


def choose(stats, available, rng=random, explore_rate=None, situation=None):
    """Returns (activity, mode)."""
    if explore_rate is None:  # exploration is off in the fast demo
        explore_rate = 0 if os.environ.get("AURA_FAST") == "1" else EXPLORE_RATE
    proven = [n for n in available if qualifies(stats, n)]
    if proven:
        best = max(proven, key=lambda n: rank_key(stats, n))
        others = [n for n in available if n != best]
        if others and rng.random() < explore_rate:
            return sample(stats, others, rng), "explore"
        return best, "best"
    promising = [n for n in available
                 if stats.get(n, [0, 0])[0] > stats.get(n, [0, 0])[1]]
    if promising:
        return max(promising, key=lambda n: rank_key(stats, n)), "confirm"
    first = FIRST_PICK.get(situation)
    if first in available and not any(sum(v) for v in stats.values()):
        return first, "matched"
    return sample(stats, available, rng), "learning"


def explain(stats, name, mode, situation):
    successes, failures = stats.get(name, [0, 0])
    record_ = f"HR dropped after {successes} of {successes + failures} tries"
    situation = situation.replace("_", " ")
    return {
        "best": f"Your top choice for {situation}. {record_}. "
                "This doesn't guarantee it will drop again.",
        "confirm": f"{record_}. Trying it again to confirm.",
        "explore": "Occasionally trying something else, in case it works better.",
        "learning": "Still learning what works for you.",
        "matched": f"A first try, matched to your main complaint ({situation}).",
        "find_cause": "Chosen to help narrow down the cause.",
    }[mode]


def personalized(stats, eligible):
    """The current best activity, or None while still learning."""
    proven = [n for n in eligible if qualifies(stats, n)]
    if not proven:
        return None
    best = max(proven, key=lambda n: rank_key(stats, n))
    successes, failures = stats[best]
    return {"session": best, "helped": successes, "tries": successes + failures,
            "confidence": round(confidence(successes, failures), 2)}


def summary(user, situation, eligible):
    stats = counts(user, situation)
    rows = []
    for session in eligible:
        successes, failures = stats.get(session, [0, 0])
        rows.append({"session": session, "helped": successes,
                     "tries": successes + failures,
                     "confidence": round(confidence(successes, failures), 2)})
    return {"user": user, "situation": situation,
            "scores": sorted(rows, key=lambda r: r["confidence"], reverse=True),
            "personalized": personalized(stats, eligible)}
