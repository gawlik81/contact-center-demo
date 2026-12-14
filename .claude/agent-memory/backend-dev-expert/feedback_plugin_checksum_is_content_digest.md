---
name: plugin-checksum-is-content-digest
description: plugin_version.checksum_sha256 to content digest (wpisy ZIP bez manifestu), NIE hash całego pliku; jedna definicja w PluginContentDigest
metadata:
  type: feedback
---

`plugin_version.checksum_sha256` = `manifest.checksumSha256` = SHA-256 po wpisach ZIP (bez `META-INF/plugin-manifest.json`, bez katalogów, posortowane po nazwie, `UTF-8(nazwa)||bajty`). NIGDY nie porównuj z hashem całego pliku. Jedyna definicja: `domain.plugin.PluginContentDigest` (ofJar(Path|byte[]), ofZip) - używa jej upload (`PluginValidationServiceImpl`) i runtime (`PluginRuntimeManagerImpl.downloadJarToLocalCache`, `PluginJarIntegrity.localCopyChanged`).

**Why:** BE-246 (tura 83) liczył `sha256(jarBytes)` -> każde enable wtyczki z uploadu = 500 (PluginActivationException). Testy przechodziły, bo fixtures ustawiały checksum jako hash całego pliku (JAR-y testowe bez manifestu).

**How to apply:** fixtures testowe używają `PluginTestDigest.of(...)`; test regresji = JAR z manifestem (`RuntimeTestPluginBuilder.withUploadManifest`), gdzie digest != hash pliku. `PluginContentDigestTest` przypina wartość. Pułapka Mockito: `when(storage.downloadJar(..))` na istniejącym stubie wykonuje stary answer (licznik pobrań +1) - użyj `doAnswer().when()`. Pole handle: `jarContentDigest`. `PluginActivationException` -> 422 z ogólnym komunikatem (bez hashy/objectKey), Timeout 409, Capacity 503+Retry-After.
