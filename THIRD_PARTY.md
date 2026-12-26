# Third-party work used in Harf

| Project | Used for | License |
|---|---|---|
| [Backdrop (AndroidLiquidGlass)](https://github.com/Kyant0/AndroidLiquidGlass) by Kyant (Copyright 2025 Kyant) | Lens equation and its starting values in the glass shader, modified | [Apache-2.0](licenses/Apache-2.0.txt) |
| [IBM Plex Sans Arabic](https://github.com/IBM/plex) by IBM | Interface text | [SIL OFL 1.1](licenses/IBMPlexSansArabic-OFL.txt) |
| [Rakkas](https://github.com/zeynepakay/Rakkas) by Zeynep Akay | Clock digits | [SIL OFL 1.1](licenses/Rakkas-OFL.txt) |
| [Lemura Arabic ASR Lite](https://huggingface.co/lemuralabs/lemura-arabic-asr-lite) by Lemura Labs, adapted from the NVIDIA FastConformer foundation | Speech to text. The model file is not in this repository; `tools/ear/make.py` builds it, quantised to 4 and 8 bits and compiled for Hexagon v68 | [CC BY 4.0](licenses/LemuraArabicASRLite-CC-BY-4.0.txt) |

The build also downloads libraries that are not in this repository. One of them, `com.qualcomm.qti:qnn-runtime`, is Qualcomm's proprietary runtime under its own license, so an APK built from this source contains code that is not open source.
