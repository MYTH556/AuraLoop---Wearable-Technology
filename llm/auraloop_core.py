import math
import random
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple
import numpy as np

CAUSES = [
    "acute_mental_stress",
    "mental_fatigue",
    "physical_under_recovery",
    "low_alertness_inactivity",
]

TESTS = {
    "slow_breathing": "Slow breathing (measure post-session during normal breathing)",
    "quiet_eyes_closed_rest": "Quiet eyes-closed rest",
    "lying_down_then_standing": "Lying down rest, then standing",
    "light_movement": "Light movement",
}

# Expected (delta_mean_hr_bpm, delta_log_rmssd) for each (cause, test) pair
LIKELIHOOD_MEANS: Dict[Tuple[str, str], Tuple[float, float]] = {
    ("acute_mental_stress",      "slow_breathing"):           (-7.5, +0.35),
    ("mental_fatigue",           "slow_breathing"):           (-1.5, +0.05),
    ("physical_under_recovery",  "slow_breathing"):           (-1.0, +0.04),
    ("low_alertness_inactivity", "slow_breathing"):           (-0.5, +0.02),

    ("acute_mental_stress",      "quiet_eyes_closed_rest"):   (-3.0, +0.12),
    ("mental_fatigue",           "quiet_eyes_closed_rest"):   (-6.5, +0.30),
    ("physical_under_recovery",  "quiet_eyes_closed_rest"):   (-2.5, +0.08),
    ("low_alertness_inactivity", "quiet_eyes_closed_rest"):   (-1.0, -0.02),

    ("acute_mental_stress",      "lying_down_then_standing"): (-2.0, +0.08),
    ("mental_fatigue",           "lying_down_then_standing"): (-2.5, +0.10),
    ("physical_under_recovery",  "lying_down_then_standing"): (-8.0, +0.32),
    ("low_alertness_inactivity", "lying_down_then_standing"): (+1.0, -0.04),

    ("acute_mental_stress",      "light_movement"):           (+2.0, -0.08),
    ("mental_fatigue",           "light_movement"):           (+1.5, -0.05),
    ("physical_under_recovery",  "light_movement"):           (+6.0, -0.22),
    ("low_alertness_inactivity", "light_movement"):           (-4.5, +0.24),
}

SIGMA_HR = 2.2
SIGMA_LOG_RMSSD = 0.12


def gaussian_pdf(x: float, mu: float, sigma: float) -> float:
    return (1.0 / (sigma * math.sqrt(2.0 * math.pi))) * math.exp(-0.5 * ((x - mu) / sigma) ** 2)


def shannon_entropy(probs: Dict[str, float]) -> float:
    return -sum(p * math.log2(p) for p in probs.values() if p > 1e-12)


class WristbandSimulator:
    def __init__(self, true_cause: str, base_hr: float = 86.0, base_rmssd: float = 28.0):
        self.true_cause = true_cause
        self.base_hr = base_hr
        self.base_rmssd = base_rmssd

    def sample_window(self, test_applied: Optional[str] = None, n_packets: int = 30) -> List[Dict]:
        d_hr, d_log_rmssd = (0.0, 0.0)
        if test_applied:
            d_hr, d_log_rmssd = LIKELIHOOD_MEANS[(self.true_cause, test_applied)]

        target_hr = self.base_hr + d_hr + random.gauss(0, 1.0)
        target_log_rmssd = math.log(self.base_rmssd) + d_log_rmssd + random.gauss(0, 0.05)

        packets = []
        for _ in range(n_packets):
            is_noisy = random.random() < 0.10  # ~10% motion artifacts
            sqi = round(random.uniform(0.2, 0.55), 2) if is_noisy else round(random.uniform(0.82, 0.99), 2)
            hr_noise = random.uniform(12.0, 22.0) if is_noisy else random.gauss(0, 1.2)
            rmssd_val = math.exp(
                target_log_rmssd + (random.uniform(-0.5, 0.5) if is_noisy else random.gauss(0, 0.06))
            )
            packets.append({
                "hr": round(target_hr + hr_noise, 2),
                "rmssd": round(max(5.0, rmssd_val), 2),
                "sqi": sqi,
            })
        return packets


def extract_clean_features(packets: List[Dict], min_sqi: float = 0.75) -> Tuple[float, float, float]:
    clean = [p for p in packets if p["sqi"] >= min_sqi]
    if not clean:
        raise ValueError("Insufficient clean packets; stay still and re-measure.")
    mean_hr = float(np.mean([p["hr"] for p in clean]))
    mean_log_rmssd = float(np.mean([math.log(p["rmssd"]) for p in clean]))
    retention = len(clean) / len(packets)
    return mean_hr, mean_log_rmssd, retention


@dataclass
class LoopRecord:
    loop: int
    test: str
    delta_hr: float
    delta_log_rmssd: float
    priors: Dict[str, float]
    posteriors: Dict[str, float]
    entropy: float


@dataclass
class AuraLoopEngine:
    probs: Dict[str, float] = field(default_factory=lambda: {c: 0.25 for c in CAUSES})
    min_loops: int = 2
    max_loops: int = 5
    conf_threshold: float = 0.85
    logs: List[LoopRecord] = field(default_factory=list)

    def set_intake_priors(self, weights: Dict[str, float]) -> Dict[str, float]:
        total = sum(max(1e-3, weights.get(c, 0.25)) for c in CAUSES)
        self.probs = {c: max(1e-3, weights.get(c, 0.25)) / total for c in CAUSES}
        return self.probs

    def update_belief(
        self,
        test: str,
        pre_features: Tuple[float, float],
        post_features: Tuple[float, float],
    ) -> Dict[str, float]:
        delta_hr = post_features[0] - pre_features[0]
        delta_log_rmssd = post_features[1] - pre_features[1]

        unnorm = {}
        for c in CAUSES:
            mu_hr, mu_lrmssd = LIKELIHOOD_MEANS[(c, test)]
            lik = gaussian_pdf(delta_hr, mu_hr, SIGMA_HR) * gaussian_pdf(
                delta_log_rmssd, mu_lrmssd, SIGMA_LOG_RMSSD
            )
            unnorm[c] = lik * self.probs[c]

        z = sum(unnorm.values()) + 1e-15
        posteriors = {c: unnorm[c] / z for c in CAUSES}

        self.logs.append(
            LoopRecord(
                loop=len(self.logs) + 1,
                test=test,
                delta_hr=round(delta_hr, 2),
                delta_log_rmssd=round(delta_log_rmssd, 3),
                priors=dict(self.probs),
                posteriors=dict(posteriors),
                entropy=round(shannon_entropy(posteriors), 3),
            )
        )
        self.probs = posteriors
        return posteriors

    def select_next_test(self, excluded_tests: Optional[List[str]] = None) -> str:
        excluded = set(excluded_tests or [])
        candidates = [t for t in TESTS if t not in excluded] or list(TESTS.keys())

        rng = np.random.default_rng(7)
        best_test, max_info_gain = candidates[0], -1.0
        current_entropy = shannon_entropy(self.probs)

        for test in candidates:
            expected_post_entropy = 0.0
            for c, p_c in self.probs.items():
                mu_hr, mu_lrmssd = LIKELIHOOD_MEANS[(c, test)]
                sim_dhr = rng.normal(mu_hr, SIGMA_HR, size=80)
                sim_dlr = rng.normal(mu_lrmssd, SIGMA_LOG_RMSSD, size=80)
                for d_hr, d_lr in zip(sim_dhr, sim_dlr):
                    unnorm = {
                        cj: gaussian_pdf(d_hr, LIKELIHOOD_MEANS[(cj, test)][0], SIGMA_HR)
                        * gaussian_pdf(d_lr, LIKELIHOOD_MEANS[(cj, test)][1], SIGMA_LOG_RMSSD)
                        * self.probs[cj]
                        for cj in CAUSES
                    }
                    z = sum(unnorm.values()) + 1e-15
                    post = {cj: unnorm[cj] / z for cj in CAUSES}
                    expected_post_entropy += (p_c / 80.0) * shannon_entropy(post)

            info_gain = current_entropy - expected_post_entropy
            if info_gain > max_info_gain:
                max_info_gain = info_gain
                best_test = test

        return best_test

    def check_status(self, excluded_tests: Optional[List[str]] = None) -> Dict:
        n_loops = len(self.logs)
        top_cause = max(self.probs, key=self.probs.get)
        top_conf = self.probs[top_cause]

        if n_loops >= self.min_loops and top_conf >= self.conf_threshold:
            return {"status": "converged", "cause": top_cause, "confidence": round(top_conf, 3)}
        if n_loops >= self.max_loops:
            return {"status": "inconclusive", "cause": top_cause, "confidence": round(top_conf, 3)}
        return {"status": "continue", "next_test": self.select_next_test(excluded_tests)}