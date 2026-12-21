$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    if (-not $env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME = Join-Path $env:ANDROID_HOME 'ndk/27.1.12297006' }
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS = '-C link-arg=-Wl,-z,max-page-size=16384'
    cargo test --workspace --locked
    if ($LASTEXITCODE) { throw 'Rust tests failed' }
    cargo ndk -t arm64-v8a -P 26 -o android/app/src/main/jniLibs build -p erp-app --lib --release --locked
    if ($LASTEXITCODE) { throw 'Native build failed' }
    & ./android/gradlew.bat -p android :app:assembleSideloadDebug
    if ($LASTEXITCODE) { throw 'Android build failed' }
    Get-Item android/app/build/outputs/apk/sideload/debug/app-sideload-debug.apk
} finally { Pop-Location }
