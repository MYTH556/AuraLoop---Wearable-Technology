"""Experiment instructions. Timings are prototype defaults, not validated."""
SESSIONS = {
    "paced_breathing": {
        "title": "Paced breathing", "activity_s": 180, "settle_s": 60,
        "instructions": "Sit comfortably. Inhale for 4 seconds and exhale for 6 seconds. "
                        "Don't force deep breaths. Stop if dizzy. Afterwards breathe normally."},
    "music": {
        "title": "Calm music", "activity_s": 180, "settle_s": 60,
        "instructions": "Sit and listen to calm music at a comfortable volume. "
                        "Afterwards turn it off and stay seated."},
    "pmr": {
        "title": "Progressive muscle relaxation", "activity_s": 300, "settle_s": 60,
        "instructions": "Gently tense, then relax, one muscle group at a time. "
                        "Skip painful or injured areas. Stop if anything hurts."},
    "hydration": {
        "title": "Hydration", "activity_s": 120, "settle_s": 600,
        "instructions": "Comfortably sip about 250 ml of water. Don't force it. "
                        "Skip this if you are on a fluid limit or cannot drink safely."},
    "change_environment": {
        "title": "Change of environment", "activity_s": 120, "settle_s": 180,
        "instructions": "Only if safe, move to a quieter or more comfortable place, "
                        "then sit down."},
}
