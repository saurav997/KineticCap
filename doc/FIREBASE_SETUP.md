# Firebase and Google Cloud setup for KineticCap

Follow these steps in order. You are creating the online account system. The app still records on the phone with no network. After this setup, a person can create an email account and see the same sessions and settings on their other devices.

The Android application id is `com.kineticcap.mocap`. Type it exactly when Firebase asks for the package name.

## 1. Create the Firebase project and the Google Cloud project

1. Open a browser and go to [https://console.firebase.google.com/](https://console.firebase.google.com/).
2. Sign in with the Google account that should own this app.
3. Click **Create a project** (or **Add project**).
4. Name it `KineticCap`. Click **Continue**.
5. Google creates a Google Cloud project with the same name behind the scenes. You do not create a second project by hand.
6. Turn Google Analytics off for this first setup. Click **Create project** and wait until it says the project is ready.
7. Click **Continue** to open the project.

## 2. Add the Android app and download google-services.json

1. On the project overview, click the Android icon.
2. In **Android package name**, enter `com.kineticcap.mocap`.
3. App nickname: `KineticCap`. Leave the debug signing certificate empty for now.
4. Click **Register app**.
5. Click **Download google-services.json**. Keep that file. You will place it in step 7.
6. Click **Next** through the Gradle snippets. This repository already wires those lines when the file is present. Click **Continue to console**.

## 3. Turn on Email/Password sign-in

1. In the left menu, open **Build**, then **Authentication**.
2. Click **Get started**.
3. Open the **Sign-in method** tab.
4. Click **Email/Password**.
5. Turn **Enable** on. Leave email link (passwordless) off.
6. Click **Save**.

## 3b. Turn on Google sign-in

The app already shows **Sign in with Google** on Settings. Nothing else in the app has to be written. The Google account becomes a Firebase user. Sessions and settings then live under `users/{that user id}`.

1. In **Authentication → Sign-in method**, open **Google**, turn it on, set a support email, and save.
2. Open **Project settings → Your apps** and confirm the Android package is `com.kineticcap.mocap`.
3. Add the SHA-1 and SHA-256 of every key that signs an install. The debug key on the development computer is:
   - SHA-1: `86:88:DE:B4:15:E3:75:FB:6D:8A:DF:BA:10:0E:DE:52:BD:C0:9F:FC`
   - SHA-256: `FC:72:87:ED:A2:AD:A6:0A:3D:C2:36:AE:E8:C5:48:CB:02:DA:E3:0A:22:F6:A8:3E:20:20:25:73:58:53:09:EC`
4. Add the release key too, and the Play app-signing SHA-1 if you ship through Play.
5. Download `google-services.json` again and replace `app/google-services.json`. The file must contain a Web client (`client_type` 3). That id is what the account picker uses.
6. In Google Cloud, open **APIs & Services → OAuth consent screen** for this same project. Keep the scopes `openid`, `email`, and `profile`.
7. In **Testing**, only listed test users can sign in. Click **Publish app** so any Google account can sign in.
8. Do not create the Firebase user by hand. The first successful Google sign-in creates it. The same Google account on another phone gets the same user id.

## 4. Create the Cloud Firestore database

1. In the left menu, open **Build**, then **Firestore Database**.
2. Click **Create database**.
3. Choose **Standard edition**.
4. Pick a location close to your users (for example `nam5` if you are in the United States). You cannot change this later.
5. Start in **production mode**. Click **Create**.

## 5. Set rules so a person can only read their own data

1. Open the **Rules** tab on the Firestore page.
2. Replace the whole editor with the rules below.
3. Click **Publish**.

```
rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    match /users/{userId}/{document=**} {
      allow read, write: if request.auth != null && request.auth.uid == userId;
    }
  }
}
```

A signed-in person can read and write only under `users/` plus their own user id. Another account cannot open that folder. The same rule text is in `firebase/firestore.rules`.

## 6. Optional: turn on Firebase Storage

Skip this if you only want sessions and settings. Turn it on later if you want to upload export files.

1. In the left menu, open **Build**, then **Storage**.
2. Click **Get started** and use the same location as Firestore.
3. Open **Rules** and publish:

```
rules_version = '2';
service firebase.storage {
  match /b/{bucket}/o {
    match /users/{userId}/{allPaths=**} {
      allow read, write: if request.auth != null && request.auth.uid == userId;
    }
  }
}
```

The same text is in `firebase/storage.rules`. The app records without Storage.

## 7. Put google-services.json in the Android project

1. Copy the file you downloaded in step 2.
2. Place it here, next to `build.gradle.kts` inside the app module:

```
app/google-services.json
```

3. Do not commit that file. It is listed in `.gitignore` if it contains project keys you do not want public. The debug build still succeeds when the file is absent. Sync then shows as not set up, and recording still works.
4. Rebuild:

```bat
gradlew.bat :app:assembleDebug
```

## 8. Check it with one test account on two devices

1. Install the debug APK on phone A and on phone B (or one phone and one emulator). Both need the build that includes `app/google-services.json`.
2. On phone A, open **Settings**, choose **Create account**, and enter an email and a password you can remember. Example: `sync-test@example.com`.
3. Record a short movement and save it. Confirm the sync line changes from queued to synced when the phone is online.
4. Turn on airplane mode on phone A. Change a setting or save another session. The sync line should say the change is waiting offline.
5. Turn airplane mode off. Wait. The line should return to synced.
6. On phone B, open **Settings** and sign in with the same email and password.
7. Open **Sessions**. The session from phone A should appear without recording it again. A setting you changed on phone A should match on phone B.
8. Sign out on phone B. Those sessions should leave the signed-in view. Signing back in brings them back.

If phone B stays empty, check that both installs use package `com.kineticcap.mocap`, that Email/Password is enabled, and that the Firestore rules were published.
