# SUPER POWER CAMERA — Play Store প্রকাশ গাইড (বাংলা)

## এখন যা তৈরি আছে
- ✅ `privacy.html` — Privacy Policy (Play Console-এ URL লাগবে; GitHub Pages/Vercel-এ হোস্ট করে লিংক দাও)
- ✅ Data Safety উত্তর নিচে তৈরি
- ✅ Release signing ব্যবস্থা `android/app/build.gradle`-এ (নিজের keystore দিলে সেটা, না দিলে stable debug key)
- ✅ AAB বানানোর workflow লেখা নিচে (`.github/workflows/build-aab.yml` নামে পেস্ট করতে হবে — integration workflow পুশ করতে পারে না)

## ⚠️ Play-তে দেওয়ার আগে অবশ্যই
1. **নিজের release keystore বানাও** (একবারই, হারালে আপডেট দেওয়া যাবে না — ব্যাকআপ রাখো):
   ```
   keytool -genkeypair -v -keystore super-power-camera.jks -alias spc -keyalg RSA -keysize 2048 -validity 10000
   ```
   GitHub repo → Settings → Secrets → Actions-এ রাখো:
   `RELEASE_KEYSTORE_B64` (ফাইলের base64), `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`।
   keystore ফাইল/পাসওয়ার্ড কখনো repo-তে পুশ বা চ্যাটে দিও না।
2. **REQUEST_INSTALL_PACKAGES পারমিশন Play সংস্করণ থেকে সরাও** — Play policy-তে এই পারমিশন সাধারণ অ্যাপের জন্য অনুমোদিত নয়; Play থেকে আপডেট আসবে, in-app GitHub আপডেট Play বিল্ডে বন্ধ রাখো।
3. **targetSdk বাড়াও** — Play-এর বর্তমান target API requirement অনুযায়ী `compileSdk/targetSdk` 35+ করে ফোনে আবার টেস্ট করো।
4. Play Console ডেভেলপার অ্যাকাউন্ট ($25 একবার) + পরিচয় যাচাই; নতুন personal অ্যাকাউন্টে closed testing (নির্দিষ্ট tester/দিন) লাগতে পারে — Console-এ যা দেখায় সেটাই মানো।
5. স্টোর লিস্টিং: আইকন 512×512, feature graphic 1024×500, ফোন স্ক্রিনশট কমপক্ষে ২টা, ছোট/বড় বিবরণ, ক্যাটাগরি Photography, content rating প্রশ্নপত্র, target audience।

## Data Safety ফর্মের উত্তর (তৈরি)
- Data collected: **No** — অ্যাপ ব্যক্তিগত ডাটা সংগ্রহ/শেয়ার করে না (ক্যামেরা/মাইক/ফেস বিশ্লেষণ on-device; ভিডিও কল peer-to-peer, রেকর্ড হয় না)।
- Data shared: **No**।
- Security: ডাটা transit-এ encrypted (HTTPS/WebRTC DTLS-SRTP)।
- Data deletion: অ্যাকাউন্ট নেই; local ডাটা আনইনস্টলেই মুছে যায়।
- নোট: PeerJS সিগন্যালিং ও পাবলিক API অনুরোধে IP যেতে পারে — Console-এ জিজ্ঞেস করলে সৎভাবে উল্লেখ করো।

## AAB workflow (`.github/workflows/build-aab.yml` নামে পেস্ট করো)
```yaml
name: Build AAB (Play Store)
on:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  bundle:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Sync web app into Android assets
        run: cp index.html icon.svg manifest.json sw.js android/app/src/main/assets/
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: '17' }
      - uses: gradle/actions/setup-gradle@v4
        with: { gradle-version: '8.7' }
      - name: Decode release keystore
        env:
          KS_B64: ${{ secrets.RELEASE_KEYSTORE_B64 }}
        run: |
          if [ -n "$KS_B64" ]; then echo "$KS_B64" | base64 -d > android/app/release.jks; fi
      - name: Build release AAB
        working-directory: android
        env:
          RELEASE_STORE_FILE: app/release.jks
          RELEASE_STORE_PASSWORD: ${{ secrets.RELEASE_STORE_PASSWORD }}
          RELEASE_KEY_ALIAS: ${{ secrets.RELEASE_KEY_ALIAS }}
          RELEASE_KEY_PASSWORD: ${{ secrets.RELEASE_KEY_PASSWORD }}
        run: gradle bundleRelease --no-daemon
      - uses: actions/upload-artifact@v4
        with:
          name: super-power-camera-aab
          path: android/app/build/outputs/bundle/release/app-release.aab
```
Actions → Build AAB → Run workflow → artifact থেকে `.aab` নামিয়ে Play Console-এ আপলোড করো।
Secrets না দিলে AAB stable debug key দিয়ে সাইন হবে — সেটা Play-তে চলবে না, শুধু টেস্টের জন্য।

## সৎ সীমা
- Play review পাসের গ্যারান্টি নেই; camera/mic/location পারমিশনের কারণ লিস্টিংয়ে পরিষ্কার লিখো।
- Thermal/X-Ray simulation — বিবরণে "simulation/effect" লিখো, আসল সেন্সর দাবি করো না।
- Face age/emotion অনুমান — medical দাবি করো না।
