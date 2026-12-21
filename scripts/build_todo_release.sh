#!/usr/bin/env bash
set +x
set -euo pipefail
[[ "$GH_REPO" == 'z2846852/mytodo' ]]
expected="$MYTODO_EXPECTED_PIN"
key_fingerprint="$(keytool -exportcert -storetype PKCS12 -keystore "$MYTODO_KEYSTORE" -storepass:env MYTODO_KEY_PASSWORD -alias mytodo | sha256sum | cut -d ' ' -f 1)"
[[ "$key_fingerprint" == "$expected" ]] || { echo 'My Todo signing certificate mismatch'; exit 1; }
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Android SDK missing}}"
tools="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
released_tags="$(gh release list --repo "$GH_REPO" --limit 200 --json tagName,isDraft --jq '.[] | select(.isDraft == false).tagName')"
latest="$(printf '%s\n' "$released_tags" | grep -E '^v0\.1\.[0-9]+$' | sort -V | tail -1 || true)"
if [[ -n "$latest" ]]; then
  [[ "$GITHUB_RUN_NUMBER" -gt "${latest##*.}" ]] || { echo 'Non-monotonic version'; exit 1; }
  prior="$RUNNER_TEMP/previous-mytodo"
  mkdir -p "$prior"
  gh release download "$latest" --repo "$GH_REPO" --pattern MyTodo-release.apk --dir "$prior"
  java --class-path "$tools/lib/apksigner.jar" scripts/VerifyTodoApk.java "$expected" "$prior/MyTodo-release.apk"
fi
unset GH_TOKEN
gradle :app:assembleRelease --no-daemon "-PtodoVersion=$GITHUB_RUN_NUMBER"
unset MYTODO_KEY_PASSWORD
cp app/build/outputs/apk/release/app-release.apk MyTodo-release.apk
java --class-path "$tools/lib/apksigner.jar" scripts/VerifyTodoApk.java "$expected" MyTodo-release.apk
badging="$("$tools/aapt" dump badging MyTodo-release.apk)"
grep -Fq "package: name='com.z2846852.mytodo' versionCode='$GITHUB_RUN_NUMBER' versionName='0.1.$GITHUB_RUN_NUMBER'" <<< "$badging"
grep -Fxq "application-label:'My Todo'" <<< "$badging"
