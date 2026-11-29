"""Picks the session with the highest expected information gain."""
from math import log2

from backend import beliefs


def entropy(p):
    return -sum(v * log2(v) for v in p.values() if v > 0)


def expected_gain(prior, session, times_used_before=0):
    """Expected drop in uncertainty (bits), using the assumed likelihoods."""
    after = 0.0
    for i in range(len(beliefs.OUTCOMES)):
        joint = {c: prior[c] * beliefs.LIKELIHOODS[session][c][i] for c in beliefs.CAUSES}
        chance = sum(joint.values())
        after += chance * entropy(beliefs.normalize(joint))
    gain = max(0.0, entropy(prior) - after)
    # Heuristic: each repeat halves the score, like the weaker update.
    return gain * 0.5 ** times_used_before


def rank(prior, history, declined=()):
    scores = []
    for session in beliefs.LIKELIHOODS:
        if session in declined:
            continue
        used = sum(h["session"] == session for h in history)
        scores.append({"session": session,
                       "expected_gain_bits": round(expected_gain(prior, session, used), 4),
                       "times_used": used})
    return sorted(scores, key=lambda s: s["expected_gain_bits"], reverse=True)
