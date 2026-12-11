# PackSmart v4 – AI-assisted food packaging advisor

Type a food (idli, momos, pani puri, pizza, biryani, instant noodles, basmati rice, mango pickle, chai ...) and get the best
packaging with a picture, an everyday example, a plain-language reason, a practical tip and the options that were ruled out.
Version 4 adds an optional **AI second opinion**.

## Run
```bash
export GEMINI_API_KEY=your-gemini-key   # optional - without it the app runs in rule-based mode
mvn spring-boot:run                     # open http://localhost:8080
mvn test                              # offline, no key needed
```
In IntelliJ: open `pom.xml` as a project, then run `PackSmartApplication`. To enable the AI: Run > Edit Configurations >
PackSmartApplication > Environment variables > `GEMINI_API_KEY=your-key`.

## Choosing the AI provider
| Setting (environment variable) | Meaning |
|---|---|
| `GEMINI_API_KEY` | Your Google Gemini key (default provider) |
| `GEMINI_MODEL` | Gemini model name, default `gemini-3.5-flash-lite` (change it if your key does not support it) |
| `GEMINI_THINKING_LEVEL` | `MINIMAL` (default, fastest), `LOW`, `MEDIUM`, `HIGH`, or empty for the model default |
| `PACKSMART_PREFETCH` | `true` (default) starts the second opinion in the background |
| `PACKSMART_LLM_PROVIDER` | `gemini` (default) or `anthropic` |
| `ANTHROPIC_API_KEY`, `ANTHROPIC_MODEL` | Only if you switch the provider to `anthropic` |

The AI code sits behind the `LlmClient` interface, so providers are interchangeable.

## Speed and saved foods (v4 fast)
* **Faster AI:** the Gemini model is asked to think as little as possible (`GEMINI_THINKING_LEVEL=MINIMAL`); the default model is a light one
  (`gemini-3.5-flash-lite`).
* **Fewer AI calls:** a plain food name (up to 3 words) that is in the catalogue is not sent to the AI to be understood, and explanations
  and second opinions are remembered, so the same request is never asked twice.
* **Background second opinion:** right after a recommendation, the AI second opinion starts in the background, so it is usually ready when you
  click the button. It uses one extra AI call per search; set `PACKSMART_PREFETCH=false` if you hit rate limits (429).
* **Timing in the console:** every AI call logs a line like `AI call 'second opinion' took 1800 ms`.
* **New dishes are saved:** when the AI profiles a food that is not in the catalogue, it is saved to `data/learned-foods.json` (next to the
  project, created automatically) and loaded again at every start. Only short, clean names (up to 4 words) are saved. Saved foods stay flagged
  "AI-estimated" until you review them; to make one permanent, copy its entry into `src/main/resources/data/commodities.json` and set
  `aiInferred` to `false`. Set `PACKSMART_LEARNED_FILE` to change the file location.

## How the AI is used
| Feature | Needs API key? | What happens |
|---|---|---|
| Packaging recommendation | No | A rule-based scoring engine chooses from the 33 catalogue materials. The AI never makes this decision. |
| Understand full sentences | Yes | The LLM turns "20 idlis for 1 day, eco-friendly" into structured requirements. |
| Foods not in the catalogue | Yes | The LLM builds a profile (flagged "AI-estimated"). |
| Written explanation | Yes | The LLM explains the engine's ranking using only its scores. |
| **AI second opinion (new in v4)** | Yes | Click "Get AI second opinion". The LLM suggests up to 3 packaging ideas, including ones outside the catalogue. |

### AI second opinion
* The AI sees only the food's profile, not our ranking, so its opinion is independent.
* Each idea is tagged: **same as the engine's top choice**, **also in our catalogue**, or **not in our catalogue (unverified)**.
* It is always labelled as AI-generated and unchecked, and it is shown below the verified result, never instead of it.
* If the AI is off, the card says so. If the AI call fails, a friendly message is shown.
* API: `POST /api/second-opinion` with `{"commodity":"Potato chips","shelfLifeDays":120,"costWeight":0.5,"sustainabilityWeight":0.5}`.

## Other features
* 66 everyday and street foods; plurals, spellings and typos understood; "Did you mean ...?" suggestions.
* 33 packaging materials, each with an everyday example and a picture; Packaging guide page at `/materials.html`.

## API
`POST /api/recommend`, `POST /api/second-opinion`, `GET /api/foods`, `/api/commodities`, `/api/materials`, `/api/status`.

## Add or change foods and packaging
Edit `src/main/resources/data/commodities.json` and `materials.json`. Scores are indicative 0-10 values: calibrate with lab OTR/WVTR data
and shelf-life trials before commercial use.
