# Code

Everything we wrote for the project. **The final version is `Final AQI app`** (it started as our first CPU/GPU app and grew
into the final NPU app), together with the city server next to it. The other folders are earlier stages, kept so the
whole journey can be followed.

## The final system

| Folder | What is in it |
|---|---|
| [`Final AQI app/`](<Final AQI app>) | The Android app exactly as it runs on our QIDK: model testing, Drive mode, the 15-bus Fleet demo. Start with its [`setup.md`](<Final AQI app/setup.md>). |
| [`City AQI Server/`](<City AQI Server>) | The laptop server and website for the live city map (Python standard library only). |

## Earlier work (before the final app)

| Folder | What is in it |
|---|---|
| `CNN model training/`, `CNN_ResNet50/`, `CNN_MobileNetV3/`, `Transformer_Model/` | Training code for the first models: the dual-view CNN, MobileNetV3 and AQIFormer. |
| `New Dataset Model Training/` | The same models retrained on the cleaned, balanced TRAQID data. |
| `Dog Breed Finder app/` | Our warm-up project for learning the QIDK deployment flow. |

## How the pieces fit

```
 dashcam photos + weather ──► Final AQI app (QIDK)  ── NPU: AQIFormer INT8, 4 views
                                    │                  CPU: 1,800 trees, jump guard, f(v), auto power
                                    │  class + GPS + time + age, every reading
                                    ▼
                             City AQI Server (laptop) ──► website: 100 m blocks of the city
```

## AI usage and our chats

Our AI chats are available as a [shared Gemini conversation](https://share.gemini.google/AGJGYElBN3WS) and a [PDF export](../Resources/gemini-AI-chat.pdf). The [AI usage disclosure](../Resources/README.md#ai-usage-and-transparency) describes how we used AI assistance in the project.
