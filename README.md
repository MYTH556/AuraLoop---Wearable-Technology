# AuraLoop

An adaptive wellness assistant, built as a hackathon prototype: a closed loop that asks how you feel, reads heart rate from a
wristband, suggests a calming activity, measures again and updates its estimates.

**Not a medical device. It does not diagnose anything.**

![Architecture](docs/architecture.png)

## Features
- Chat or form check-in that sets starting estimates for five possible causes
- Heart rate from the wristband, checked against the user's usual resting value
- Activity choice from past results (Thompson sampling), with a cause-testing mode that picks the most informative activity
- Before/after change detection, Bayesian cause update and per-activity scores
- Live heart rate graph and profile with past results
- Conversational check-in using Gemini, with a guided fallback
- Guided paced-breathing animation with optional voice cues (scripted)
- In-app calm music (the audio file is not included)

## How the loop works
1. Check-in sets starting estimates for five possible causes.
2. Heart rate is compared with the usual resting value.
3. An activity is suggested and the user can accept or decline it.
4. After an activity, one 3 minute window records heart rate; the first minute is not scored. Some activities wait longer first.
5. Cause estimates and activity scores are updated, then the loop can continue.

## Layout
- `backend/` Python (FastAPI) server
- `frontend/` Android app (Kotlin)
- `docs/` diagram and presentation; `logs/` run logs
- `llm/` separate language-model files, not used by the running app

## Run the backend (Windows PowerShell)
```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe -m uvicorn backend.main:app --app-dir . --host 0.0.0.0
```
The server has **no password**. Use it only on a private, password-protected network
and stop it afterwards. For Gemini chat, set the `GEMINI_API_KEY` environment variable
in the same window. Never commit a key. With Gemini, typed chat text is sent to Google.

## Build the Android app
The wristband vendor's SDK is confidential and **not included**. Put your licensed
`ms_android_sdk_V1.6.0.aar` in `frontend/app/libs/`, then open `frontend/` in Android
Studio. A real phone and the band are needed.

## Limitations
- Only heart rate readings are used. We did not receive a PPG stream from the SDK in our
  tests, so heart rate variability is not computed.
- With automatic restarts, readings were about 30 seconds apart in our test.
- The cause likelihoods and detection limits are assumptions, not clinically validated.
- A change in heart rate after an activity does not prove that the activity caused it.
- Data made by `demo.py` or `simulator.py` is simulated, not real.

## Third-party tools
FastAPI, Uvicorn, Pydantic, the wristband vendor SDK and, optionally, Google Gemini.
