---
name: be338-save-data-tool
description: BE-338 narzedzie save_data bota ElevenLabs - magazyn danych, scalanie etapu VOICEBOT, znacznik zamkniecia (pulapka dla BE-339)
metadata:
  type: project
---

BE-338: hash `elevenlabs:poc:handoff:collected:<contactId>` trzyma tylko wartosci dla `bot_variables`; `escalate` przykrywa je przy odczycie.
Etap VOICEBOT: `collected_data` scalane klucz po kluczu pod `FOR UPDATE` (`CollectedDataMerge`, `metadata.escalate_keys`), nigdy `||` na calym obiekcie.
`deleteBotData` stawia `bot-data-closed:<contactId>` (48 h), bo kontakt po wznowieniu IVR zostaje w statusie `IVR`.

**Why:** review: zapis calego `collected_data` ze stalego widoku z Redis kasowal/cofal dane konsultanta; spozniony tool call nie moze odtworzyc danych osobowych.

**How to apply:** BE-339 (kolejna sesja bota tego samego kontaktu) musi zdjac znacznik `bot-data-closed` przy starcie sesji.
