# Venice Studio

A very simple Android app for the [Venice API](https://docs.venice.ai):

- **Create**: type a description, tap **Create image**. Optionally list **Things to avoid** (sent as `negative_prompt`; some models ignore it).
- **Edit**: add a photo, describe the change, tap **Edit photo**.
- **Download** saves the result to `Pictures/VeniceStudio`. You can also share it, or edit the result again.

Requests are sent with `safe_mode: false`.

**Settings** (gear icon): pick the model for creating and the model for editing from Venice's live model list.
Uncensored models are tagged and listed first, and "Uncensored models only" hides the rest.
You can also paste a different API key there. Defaults: `lustify-v8` for creating, `qwen-edit-uncensored` for editing.

## Getting the APK

GitHub Actions builds it on every push to `main`.
Open **Releases → Build N** (tag `latest`) and download `VeniceStudio.apk` on your phone.

## Updating

Settings → **Check for update** compares your build number with the latest GitHub release,
downloads the new APK and opens Android's installer. The first time, Android asks you to allow installs from Venice Studio.

## API key

The key is **not** in this repository, and the public APK has no key in it.
The first time you open the app, Settings opens: paste your Venice API key there once. It is stored only on your phone.

(Optional: a build can also include a key from the repository secret `VENICE_API_KEY`.
Only do that if the repository and its releases are private, since anyone with the APK could pull the key out.)
