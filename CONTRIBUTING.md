# Contributing

Thanks for helping out! Bug reports are most useful with the phone model, the Android version and what
Menu → Set up → page 2 shows.

## Getting started

You need JDK 17 or later and the Android SDK (platform 35). Open the folder in Android Studio, or use the
command line:

```bash
./gradlew :app:assembleDebug        # build
./gradlew :shared:jvmTest           # unit tests
./gradlew :app:lintDebug            # Android Lint
```

## Commit messages

This repository follows [Conventional Commits 1.0.0](https://www.conventionalcommits.org/en/v1.0.0/). Every
commit message must have this form:

```
<type>[optional scope][!]: <description>

[optional body]

[optional footer(s)]
```

| Type | Use it for |
|---|---|
| `feat` | A new feature |
| `fix` | A bug fix |
| `perf` | A change that improves speed, memory or battery use |
| `refactor` | A code change that neither fixes a bug nor adds a feature |
| `docs` | Documentation only |
| `test` | Adding or fixing tests |
| `style` | Formatting only, no change in behavior |
| `build` | Gradle, dependencies, packaging |
| `ci` | Continuous integration |
| `chore` | Anything else that does not touch the app's code |
| `revert` | Reverting an earlier commit |

Suggested scopes: `ios`, `android`, `camera`, `exposure`, `ui`, `menu`, `playback`, `storage`, `i18n`.

- Write in English, in the imperative mood, in lower case, with no final period: `add`, not `added`.
- Keep the first line under 72 characters, and one logical change per commit.
- Check your branch before pushing: `.github/scripts/check-commits.sh origin/main..HEAD`.
- Mark a breaking change with `!` before the colon, or with a `BREAKING CHANGE:` footer.

Examples:

```
feat(ui): add a zebra pattern to live view
fix(camera): keep the preview upright when the phone is flipped
docs: explain how to report a camera bug
feat(storage)!: move photos to DCIM/100AUBE
```

## Pull requests

- Give the pull request a title that is itself a valid Conventional Commits message.
- Say which phone or emulator you tested on, and add a screenshot if the interface changes.
- If people who use Aube will notice the change, describe it in one line of `CHANGELOG.md`, under `## Unreleased` at the
  top. Write it for them: what changes on the phone, not in the code. Do not wrap the line: a
  release would show the breaks.
- GitHub Actions checks the title, every commit message, the unit tests, Lint and the build. All must pass.

## Code guidelines

- Everything in the repository is in English: code, comments, documentation, commits, issues.
- Text shown in the app lives in `Strings.kt`, in English **and** French.
- Anything both apps need goes to `shared/src/commonMain`, without any Android or iOS class. Check the iPhone code with
  `./gradlew :shared:compileKotlinIosArm64`; it works on any system.
- The app must keep running on Android 7.0 (API 24). Guard newer APIs with `Build.VERSION.SDK_INT`.
- No runtime dependencies: Android framework and Kotlin standard library only.
- Shared logic comes with a test: `LogicTest.kt` for calculations, `FirmwareTest.kt` for the behavior of the app.

## Releasing (maintainers)

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, rename `## Unreleased` to the new version in
   `CHANGELOG.md`, and merge to `main`.
2. Open Actions → Release → Run workflow. It builds and signs the APK, builds the unsigned iPhone app with the same
   version on a Mac, then creates the tag and publishes both files, with the text of that version from `CHANGELOG.md`.
   If either app fails, nothing is published.

The workflow needs a repository secret named `SIGNING_KEYSTORE`, holding the signing keystore encoded in Base64.
Every release must be signed with the same key, or phones refuse the update. Never commit the keystore.

By contributing, you agree that your code is released under the [MIT license](LICENSE), and your text and images in
`docs/` under [CC BY 4.0](LICENSE-docs).
