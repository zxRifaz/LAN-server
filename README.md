# Android LAN Server

A lightweight, dependency-free HTTP file server app for Android that runs in the background as a foreground service.

## Features
- Shows your device's local Wi-Fi IP address and configurable port (default `8080`).
- Runs inside a foreground service with a persistent notification so it stays alive when switching apps or locking the screen.
- Built-in web UI for uploading, downloading, and deleting files from any browser on the same LAN.
- JSON endpoint at `GET /api/files`.
- Live request log inside the app.
- Built with raw `java.net.ServerSocket` — no third-party HTTP server dependencies.

## Option 1: Build APK with Android Studio
1. Extract this ZIP and open the folder in **Android Studio**.
2. Wait for Gradle sync to finish.
3. Click **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
4. Find the compiled APK at `app/build/outputs/apk/debug/app-debug.apk`.

## Option 2: Build APK without Android Studio (GitHub Actions)
1. Push this project folder to a GitHub repository.
2. Open the **Actions** tab and run **Build Android APK**.
3. Download the compiled `LanServer-debug-apk` artifact from the completed run.
