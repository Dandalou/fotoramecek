# Fotorámeček

Aplikace pro Android 7.0+ (API 24), která ze starého tabletu udělá digitální fotorámeček.
Podrobné zadání je v dokumentu „Fotorámeček pro Android – zadání aplikace“.

ID balíčku: `cz.fotoramecek` · verze 1.0.0 · minSdk 24 · targetSdk 36

## Co umí verze 1.0

- **Zdroje fotek:** složka v úložišti (výběr přes systém, bez oprávnění ke všem souborům), knihovna
  v aplikaci (Photo Picker, „Sdílet do Fotorámečku“), více složek, podsložky, automatická kontrola
  každých 15 min a ruční Obnovit.
- **HEIC a AVIF** se převádějí do JPEG: na Androidu 9+ systémovým dekodérem, na Androidu 7 a 8
  knihovnou avif-coder (Android 7 a 8). Ostatní nerozpoznané formáty se přeskočí a počítají v diagnostice.
- **Prezentace:** interval 5 s – 1 h, náhodně bez opakování / podle data / podle názvu, prolnutí,
  posun nebo bez přechodu, chytré přizpůsobení s rozmazaným pozadím, popisky, předčítání další fotky.
- **Ovládání:** klepnutí = lišta (předchozí, pauza, další, info, nastavení), tažení = další/předchozí,
  podržení 2 s = nastavení, Zpět aplikaci neukončí. Pauza nejdéle 1 hodinu.
- **Hodiny:** čas a datum podle systému, 12/24 h, sekundy, 5 pozic, 3 velikosti, automatická barva
  podle jasu fotky, ochrana proti vypálení.
- **Noc:** časové okno (i přes půlnoc a letní čas), volba Ztmavit nebo Vypnout displej, tlumené hodiny.
- **Provoz 24/7:** spuštění po startu tabletu, režim domácí aplikace (vypínatelný), spořič obrazovky,
  připnutí obrazovky, PIN do nastavení, lokální log a diagnostika.
- **Orientace:** automaticky, na šířku, na výšku. Čeština a angličtina. Systémový vzhled Material 3.
- **Soukromí:** žádné oprávnění k internetu, žádná analytika; z importovaných fotek se odstraní GPS.

## Sestavení

Potřeba je Android Studio (nebo JDK 17 + Android SDK 36).

```bash
./gradlew testDebugUnitTest      # unit testy logiky
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

Bez počítače s Android SDK: nahrajte projekt na GitHub. Workflow `.github/workflows/build.yml`
spustí testy, lint a sestaví APK; najdete je v záložce Actions jako artefakt `fotoramecek-apk`.

### Vlastní podpisový klíč (doporučeno)

Aktualizace jde nainstalovat jen přes verzi podepsanou stejným klíčem. Klíč vytvořte jednou
a zálohujte na dvě místa:

```bash
keytool -genkeypair -v -keystore fotoramecek.jks -alias fotoramecek -keyalg RSA -keysize 4096 -validity 10000
```

Pak vytvořte `keystore.properties` (není v gitu):

```
storeFile=/cesta/k/fotoramecek.jks
storePassword=…
keyAlias=fotoramecek
keyPassword=…
```

V GitHub Actions místo souboru nastavte tajné proměnné `FRAME_KEYSTORE_BASE64`
(`base64 -w0 fotoramecek.jks`), `FRAME_KEYSTORE_PASSWORD`, `FRAME_KEY_ALIAS`, `FRAME_KEY_PASSWORD`.
Bez klíče se release podepíše ladicím klíčem.

## Instalace na tablet

1. Přeneste APK na tablet (USB, e-mail, odkaz).
2. Povolte „Instalovat neznámé aplikace“ pro aplikaci, ze které APK otevíráte.
3. Nainstalujte. Nebo z počítače: `adb install -r app-release.apk`.

Aplikace je určená pro jedno zařízení a nezapisuje se u Googlu. Až Google v roce 2027 zavede
ověřování vývojářů i v Česku, půjde ji dál instalovat přes `adb` nebo rozšířeným postupem.

## Struktura

| Balíček | Obsah |
| --- | --- |
| `core` | čistá logika bez Androidu (pořadí, noční plán, přizpůsobení, PIN, sken, hodiny) + unit testy |
| `data` | nastavení (DataStore), index fotek, zdroje (SAF, knihovna), převod HEIC/AVIF, log |
| `system` | WorkManager sken, noční budíček, start po zapnutí, režim domácí aplikace, upozornění |
| `ui` | Compose obrazovky: prezentace, hodiny, nastavení, knihovna, průvodce, PIN |
| `dream` | spořič obrazovky (DreamService) se stejnou obrazovkou prezentace |

## Odchylky od zadání

- Index fotek je soubor JSON místo databáze Room (méně závislostí, stačí i pro 10 000 fotek).
- Ruční kontejner závislostí místo Hiltu.
- compileSdk 36 místo 37 (stabilní nástroje, targetSdk 36 dle požadavku Google Play).
- Kvůli nativnímu dekodéru HEIC pro Android 8 je APK větší než 10 MB.
