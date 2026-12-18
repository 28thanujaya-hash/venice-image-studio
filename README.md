# Venice Studio

A very simple Android app for the [Venice API](https://docs.venice.ai):

- **Create**: type a description, tap **Create image**.
- **Edit**: add a photo, describe the change, tap **Edit photo**.
- **Download** saves the result to `Pictures/VeniceStudio`. You can also share it, or edit the result again.

Requests are sent with `safe_mode: false`.

**Settings** (gear icon): pick the model for creating and the model for editing from Venice's live model list.
Uncensored models are tagged and listed first, and "Uncensored models only" hides the rest.
You can also paste a different API key there. Defaults: `lustify-v8` for creating, `qwen-edit-uncensored` for editing.

## Getting the APK

GitHub Actions builds it on every push to `main`.
Open **Releases → Latest build** and download `VeniceStudio.apk` on your phone.

## API key

The key is **not** in the code. It is added at build time from the repository secret `VENICE_API_KEY`
(Settings → Secrets and variables → Actions → New repository secret).
After adding or changing it, re-run the workflow (Actions → Build APK → Run workflow).

Anyone who gets the APK file can pull the key out of it, so don't share the APK, and keep the repository private.
