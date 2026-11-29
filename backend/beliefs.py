"""Discrete Bayesian engine.

ALL numbers here are ASSUMPTIONS for the prototype. They are not measured
from people and not medically validated.
"""
CAUSES = ["acute_stress", "mental_emotional_overload", "muscle_tension",
          "low_fluid_intake", "environmental_stress"]

# Assumed chance of seeing [HR drop, little change, HR rise] if a cause is true.
# Each row lists the causes in the same order as CAUSES.
_TABLE = {
    "paced_breathing": [[.70, .25, .05], [.40, .50, .10], [.35, .55, .10],
                        [.20, .70, .10], [.30, .60, .10]],
    "music": [[.40, .50, .10], [.65, .30, .05], [.25, .65, .10],
              [.15, .75, .10], [.30, .60, .10]],
    "pmr": [[.40, .50, .10], [.30, .60, .10], [.70, .25, .05],
            [.15, .70, .15], [.20, .70, .10]],
    "hydration": [[.20, .65, .15], [.20, .65, .15], [.20, .65, .15],
                  [.65, .30, .05], [.20, .65, .15]],
    "change_environment": [[.30, .50, .20], [.30, .50, .20], [.15, .65, .20],
                           [.15, .65, .20], [.70, .25, .05]],
}
LIKELIHOODS = {s: dict(zip(CAUSES, rows)) for s, rows in _TABLE.items()}
OUTCOMES = ["drop", "little_change", "rise"]
THRESHOLD_BPM = 3.0
CONFIDENCE = 0.85
MIN_LOOPS = 2
MAX_LOOPS = 5


def normalize(weights):
    total = sum(weights.values())
    return {cause: value / total for cause, value in weights.items()}


def prior_from_intake(intake):
    """intake is a dict. Missing or None answers change nothing."""
    fields = ["stress_level", "mind_tired_level", "muscle_tension_level",
              "thirst_level", "environment_discomfort_level"]
    w = {c: 1 + 2 * (intake.get(f) or 0) / 10 for c, f in zip(CAUSES, fields)}
    hours = intake.get("hours_since_drink")
    if hours is not None and hours >= 4:
        w["low_fluid_intake"] += 0.5
    return normalize(w)


def classify(change_bpm):
    if change_bpm <= -THRESHOLD_BPM:
        return "drop"
    if change_bpm >= THRESHOLD_BPM:
        return "rise"
    return "little_change"


def update(prior, session, change_bpm, times_used_before=0, outcome=None):
    """Bayes' rule. A repeated session counts for less, as it isn't new evidence."""
    outcome = outcome or classify(change_bpm)  # the detector's verdict wins
    i = OUTCOMES.index(outcome)
    strength = 0.5 ** times_used_before
    posterior = normalize({c: prior[c] * LIKELIHOODS[session][c][i] ** strength
                           for c in CAUSES})
    return outcome, posterior


def decide(probabilities, loops):
    top = max(probabilities, key=probabilities.get)
    if loops >= MIN_LOOPS and probabilities[top] >= CONFIDENCE:
        return {"status": "converged", "top_cause": top}
    if loops >= MAX_LOOPS:
        return {"status": "inconclusive", "top_cause": None}
    return {"status": "continue", "top_cause": None}
