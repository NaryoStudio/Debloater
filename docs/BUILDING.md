## 构建 / Build

使用 / Use JDK 17 or 21, Gradle 9.3.1, Android SDK 37.0, and Build Tools 36.0.0.

```sh
gradle assembleDebug lintDebug
```

APK 输出 / APK output: `app/build/outputs/apk/debug/app-debug.apk`.

### 版本合并 / Release merges

将 `release/vX.Y.Z` 合入 `main` 前，在 `app/build.gradle.kts` 将 `versionName` 设为 `X.Y.Z`，并将 `versionCode` 提高到大于已分发的所有构建（包括预览版）。通过 PR 合并，等版本检查和 APK 构建通过后再合入。

Before merging `release/vX.Y.Z` into `main`, set `versionName` to `X.Y.Z` in `app/build.gradle.kts` and increase `versionCode` above every distributed build, including previews. Merge through a pull request after the version check and APK build pass.

### 正式发布 / Publish a release

在 GitHub Actions 中一次性配置仓库签名 secrets：`RELEASE_KEYSTORE_BASE64`（Base64 编码的 keystore）、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS` 和 `RELEASE_KEY_PASSWORD`。沿用上一版的签名密钥可支持覆盖安装。

Set the repository's Android signing secrets in GitHub Actions once. Use `RELEASE_KEYSTORE_BASE64` for the Base64-encoded keystore, plus `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`. Reuse the previous release's signing key for in-place upgrades.

合并后，从 `main` 上版本号匹配的提交推送标签。Actions 将构建、签名并验证 APK，再创建 GitHub Release。

After merging, push a version tag pointing to the matching commit on `main`. Actions builds, signs, and verifies the APK, then creates the GitHub Release.

```sh
git fetch origin main
git tag vX.Y.Z origin/main
git push origin refs/tags/vX.Y.Z
```

也可以从同一个 `main` 提交推送 `publish/vX.Y.Z` 分支。签名验证成功后，Actions 会创建对应标签和 Release。

You can also push a `publish/vX.Y.Z` branch from the same `main` commit. Actions creates the tag and release after APK signature verification.

将示例中的 X.Y.Z 替换为实际版本号。Replace X.Y.Z with the intended version.

开发分支同样构建并签名预览 APK，上传为 `Debloater-release-apk` 构建产物。

Development branches also build and sign preview APKs, uploaded as the `Debloater-release-apk` artifact.
