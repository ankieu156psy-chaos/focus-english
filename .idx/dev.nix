{ pkgs, ... }:
let
  androidPkgs = import pkgs.path {
    inherit (pkgs) system;
    config = {
      allowUnfree = true;
      android_sdk.accept_license = true;
    };
  };

  androidComposition = androidPkgs.androidenv.composeAndroidPackages {
    platformVersions = [ "35" ];
    buildToolsVersions = [ "35.0.0" ];
    includeNDK = true;
    includeEmulator = false;
    includeSystemImages = false;
  };

  androidSdk = androidComposition.androidsdk;
  androidSdkRoot = "${androidSdk}/libexec/android-sdk";
in
{
  channel = "stable-24.11";

  packages = [
    pkgs.jdk17
    pkgs.gradle
    androidSdk
    pkgs.rustup
    pkgs.cargo-ndk
    pkgs.pkg-config
    pkgs.openssl.dev
    pkgs.firebase-tools
    pkgs.unzip
    pkgs.curl
  ];

  env = {
    JAVA_HOME = "${pkgs.jdk17.home}";
    ANDROID_HOME = androidSdkRoot;
    ANDROID_SDK_ROOT = androidSdkRoot;
    ANDROID_NDK_HOME = "${androidSdkRoot}/ndk-bundle";
    CARGO_HOME = "/home/user/.cargo";
    RUSTUP_HOME = "/home/user/.rustup";
    PATH = [
      "/home/user/.cargo/bin"
      "${androidSdkRoot}/platform-tools"
    ];
  };

  idx = {
    extensions = [
      "rust-lang.rust-analyzer"
      "fwcd.kotlin"
      "vscjava.vscode-gradle"
    ];

    workspace = {
      onCreate = {
        setup-rust-android = ''
          set -euo pipefail
          rustup default stable >/dev/null 2>&1 || rustup toolchain install stable --profile minimal
          rustup target add aarch64-linux-android
          chmod +x scripts/build-android.sh mobile-android/gradlew
          if [ ! -f mobile-android/gradle/wrapper/gradle-wrapper.jar ]; then
            (cd mobile-android && gradle wrapper --gradle-version 8.9)
          fi
          if ! command -v uniffi-bindgen >/dev/null 2>&1 || ! uniffi-bindgen --version 2>/dev/null | grep -q '0\.28\.'; then
            if [ -f core/src/bin/uniffi-bindgen.rs ]; then
              cargo install --path core --bin uniffi-bindgen --locked --force
            else
              TMP_UNIFFI="$(mktemp -d)"
              mkdir -p "$TMP_UNIFFI/src"
              printf '[package]\nname = "uniffi-bindgen-cli"\nversion = "0.28.3"\nedition = "2021"\n\n[[bin]]\nname = "uniffi-bindgen"\npath = "src/main.rs"\n\n[dependencies]\nuniffi = { version = "=0.28.3", features = ["cli"] }\n' > "$TMP_UNIFFI/Cargo.toml"
              printf 'fn main() {\n    uniffi::uniffi_bindgen_main();\n}\n' > "$TMP_UNIFFI/src/main.rs"
              cargo install --path "$TMP_UNIFFI" --bin uniffi-bindgen --force
              rm -rf "$TMP_UNIFFI"
            fi
          fi
        '';
      };

      onStart = {
        ensure-android-env = ''
          chmod +x scripts/build-android.sh mobile-android/gradlew || true
          if [ ! -f mobile-android/local.properties ]; then
            printf 'sdk.dir=%s\n' "$ANDROID_HOME" > mobile-android/local.properties
          fi
        '';
      };
    };

    previews = {
      enable = true;
      previews = { };
    };
  };
}
