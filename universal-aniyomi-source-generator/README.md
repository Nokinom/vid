# Universal Aniyomi Source Generator

This project generates **one Yuzono-compatible Aniyomi extension APK containing multiple URL-configured anime sources**. You edit only `sites.txt`; the generator creates one source declaration per URL and reuses one generic Kotlin parser.

## Important compatibility note

This targets the current `yuzono/anime-extensions` build system and its `libVersion = "14"` legacy source shim. It does not modify or replace the Aniyomi app, and it does not bundle Yūzōnō's existing extensions. The resulting APK is intended to be installed alongside your existing extension APKs.

## Add websites

Edit `sites.txt`, one homepage URL per line:

```text
https://first-anime-site.example
https://second-anime-site.example
```

The generator normalizes URLs, removes duplicates, derives a source label from each hostname, and emits multiple `source {}` declarations into one extension module.

## Build with GitHub Actions

1. Create a private or public GitHub repository from this project.
2. Edit and commit `sites.txt` with the URLs you want included.
3. Open **Actions → Build Universal Aniyomi Sources → Run workflow**.
4. Download the `universal-aniyomi-sources` artifact from the completed workflow run.
5. Install/import the APK into your Aniyomi-compatible app.

The workflow checks out Yūzōnō's extension build repository, generates the module, builds only that module, and uploads the APK artifact.

## Local generation

Clone `https://github.com/yuzono/anime-extensions` and run:

```bash
python3 generate.py --sites sites.txt --repo /path/to/anime-extensions
```

Then, from the Yūzōnō repository:

```bash
./gradlew :src:all:universalsource:assembleDebug
```

## What the generic parser attempts

- Catalog cards from common article/item/anime/movie/post structures
- Search forms discovered from the site's homepage (GET and POST forms)
- Title, poster, synopsis, and genre metadata
- Episode/watch links
- Direct MP4/HLS sources and iframe embed URLs
- Basic pagination detection

## Current limitations

This is a heuristic first implementation, not a guarantee that every URL will work. Sites that require JavaScript execution, login, anti-bot challenges, unusual API calls, custom pagination, or encrypted/obfuscated playback may not be parseable by the generic HTML adapter. An iframe URL is exposed as an embed candidate; it is not equivalent to extracting a playable stream from every host. Search and catalog extraction are also subject to each site's markup.

The first build should be treated as an experimental prototype. The exact Yūzōnō API signatures and build output must be verified by running the included CI workflow against the live upstream repository before treating the APK as production-ready. The workflow currently creates a debug-signed APK for sideloading; a later update built on a fresh GitHub runner may have a different debug signing key, so Android may require uninstalling the previous copy before installing the replacement. That can remove source/library data stored by the app.
