============================================================
ANDROID EMULATOR SETUP GUIDE
MX LINUX / DEBIAN-BASED LINUX
============================================================

PURPOSE
-------

Set up a bootable Android x86_64 emulator using KVM hardware
acceleration, suitable for Android development and automated
testing.

Default configuration:

    AVD name:       e2e_x86
    Device profile: Pixel 6
    Android API:    34
    System image:   Google APIs x86_64
    RAM:            4096 MB
    CPU cores:      4
    ADB serial:     emulator-5554

All paths are relative to the current user's home directory.
No username-specific paths are required.


1. INSTALL PREREQUISITES
------------------------

Update package lists and install required tools:

    sudo apt update &&
    sudo apt install -y default-jdk curl unzip

Verify Java:

    java -version

Java 17 or newer is recommended.

Check CPU virtualization support:

    egrep -c '(vmx|svm)' /proc/cpuinfo

An output greater than zero indicates CPU virtualization
extensions are available.

Check KVM:

    ls -l /dev/kvm

KVM must exist and be accessible to the current user.

If virtualization is unavailable, enable Intel VT-x or
AMD-V/SVM in the computer's BIOS/UEFI.

If the current user lacks KVM permissions:

    sudo usermod -aG kvm "$USER"

Log out and back in for the group membership to take effect.

If KVM itself is missing, install the appropriate KVM/QEMU
packages from the MX Linux repositories and check that
virtualization is enabled.


2. SET UP ANDROID SDK DIRECTORY
--------------------------------

Use the current user's home directory:

    export ANDROID_HOME="$HOME/Android/Sdk"
    export SDK="$ANDROID_HOME"

Create the SDK directory:

    mkdir -p "$SDK/cmdline-tools"

The resulting directory structure will be:

    ~/Android/Sdk/
        cmdline-tools/
        emulator/
        platform-tools/
        system-images/
        platforms/


3. INSTALL ANDROID COMMAND-LINE TOOLS
--------------------------------------

Download the official Linux command-line tools.

Download page:
https://developer.android.com/studio

Download:

    commandlinetools-linux-15859902_latest.zip

Install:

    TMP=$(mktemp -d) &&
    curl -fL \
      -o "$TMP/tools.zip" \
      https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip &&
    echo "4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583  $TMP/tools.zip" | sha256sum -c - &&
    unzip -q "$TMP/tools.zip" -d "$TMP" &&
    mkdir -p "$SDK/cmdline-tools/latest" &&
    cp -a "$TMP/cmdline-tools/." "$SDK/cmdline-tools/latest/" &&
    rm -rf "$TMP"

Verify installation:

    "$SDK/cmdline-tools/latest/bin/sdkmanager" --version


4. CONFIGURE ANDROID SDK PATH
------------------------------

Add Android tools to the current shell:

    export PATH="$SDK/emulator:$SDK/platform-tools:$SDK/cmdline-tools/latest/bin:$PATH"

To make this persistent for Bash:

    printf '\nexport ANDROID_HOME="$HOME/Android/Sdk"\nexport PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"\n' >> ~/.bashrc &&
    source ~/.bashrc

For Zsh, add the equivalent configuration to ~/.zshrc.


5. ACCEPT ANDROID SDK LICENSES
-------------------------------

Run:

    sdkmanager --sdk_root="$SDK" --licenses

Accept the licenses when prompted by entering:

    y

Repeat until all licenses have been processed.


6. INSTALL REQUIRED SDK PACKAGES
---------------------------------

Install platform tools, emulator and Android system image:

    sdkmanager --sdk_root="$SDK" \
      "platform-tools" \
      "emulator" \
      "system-images;android-34;google_apis;x86_64"

IMPORTANT:

Use:

    google_apis

Do NOT use:

    google_apis_playstore

The Google Play Store system image can restrict run-as
access needed by certain automated testing environments.

Android API 34 is suitable for applications with minSdk 31.


7. VERIFY KVM ACCELERATION
---------------------------

Run:

    emulator -accel-check

Expected output should include:

    KVM is installed and usable.

If KVM is unavailable, investigate before continuing.

Hardware acceleration is important for acceptable emulator
performance.

Software-only CPU emulation can be significantly slower.


8. CREATE ANDROID VIRTUAL DEVICE
---------------------------------

Create an AVD:

    avdmanager create avd \
      -n e2e_x86 \
      -k "system-images;android-34;google_apis;x86_64" \
      -d pixel_6 \
      -c 2G

When asked to create a custom hardware profile, answer:

    no

NOTE:

If avdmanager reports a missing devices.xml file, check
whether the AVD was nevertheless created:

    emulator -list-avds

If e2e_x86 appears, the AVD exists despite that warning.


9. CONFIGURE AVD HARDWARE
--------------------------

Configure memory, CPU and storage.

Defaults below assume a host machine with sufficient
available RAM and CPU resources.

    AVD=e2e_x86 &&
    CFG="$HOME/.android/avd/$AVD.avd/config.ini" &&
    sed -i -E '/^(hw.ramSize|hw.cpu.ncore|disk.dataPartition.size)=/d' "$CFG" &&
    printf '\nhw.ramSize=4096\nhw.cpu.ncore=4\ndisk.dataPartition.size=8589934592\n' >> "$CFG"

Adjust RAM and CPU settings for the host machine as needed.

Recommended:
    RAM:       4096 MB
    CPU cores: 2-4
    Storage:   8 GB


10. START THE EMULATOR
-----------------------

Close any other running Android emulators if port 5554
is already occupied.

Start:

    emulator -avd e2e_x86 -port 5554 -no-snapshot

Keep the terminal open.

Optional headless operation:

    emulator -avd e2e_x86 -port 5554 -no-snapshot -no-window


11. VERIFY EMULATOR BOOT
-------------------------

Open a second terminal.

Wait for the emulator:

    adb -s emulator-5554 wait-for-device

Wait until Android has completed startup:

    until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do
        sleep 2
    done &&
    echo "ANDROID BOOT COMPLETE"

Expected:

    ANDROID BOOT COMPLETE

Check connected devices:

    adb devices

Expected:

    emulator-5554    device

If another emulator is already using port 5554, resolve
the port conflict before proceeding.


12. DISABLE ANDROID ANIMATIONS
-------------------------------

Disable window and transition animations to improve
automated test stability:

    adb -s emulator-5554 shell settings put global window_animation_scale 0 &&
    adb -s emulator-5554 shell settings put global transition_animation_scale 0 &&
    adb -s emulator-5554 shell settings put global animator_duration_scale 0


13. INSTALL AN APPLICATION
----------------------------

Install an APK:

    adb -s emulator-5554 install /path/to/application.apk

Alternatively, for a project that provides a build and
installation script:

    ANDROID_SERIAL=emulator-5554 ./build_and_install.sh

Launch the application and verify that it starts normally.


14. TROUBLESHOOTING
--------------------

KVM DOES NOT WORK

    emulator -accel-check

Check:
    - CPU virtualization enabled in BIOS/UEFI.
    - /dev/kvm exists.
    - Current user has KVM group permissions.
    - KVM kernel modules are loaded.

EMULATOR DOES NOT BOOT

    emulator -list-avds
    adb devices

Check the emulator startup terminal for errors.

NATIVE LIBRARY ERRORS

Inspect Android logs:

    adb -s emulator-5554 logcat -d | grep -iE \
      'UnsatisfiedLinkError|dlopen failed|FATAL EXCEPTION|AndroidRuntime|linker'

Common causes:
    - Missing x86_64 native libraries.
    - Incorrect ABI configuration.
    - Incompatible shared libraries.

GRAPHICS WARNINGS

An unsupported NVIDIA Vulkan driver or other GPU driver
can cause software rendering fallback.

This is separate from KVM CPU acceleration.

Check KVM independently with:

    emulator -accel-check


15. SUCCESS CRITERIA
--------------------

[ ] Java installed and working.
[ ] CPU virtualization enabled.
[ ] KVM installed and usable.
[ ] Android command-line tools installed.
[ ] SDK licenses accepted.
[ ] Emulator package installed.
[ ] Platform tools installed.
[ ] API 34 Google APIs x86_64 image installed.
[ ] AVD e2e_x86 created.
[ ] Emulator starts successfully.
[ ] adb lists emulator-5554 as device.
[ ] sys.boot_completed returns 1.
[ ] Animations disabled.
[ ] Application installs successfully.
[ ] Application launches successfully.

============================================================
END OF GUIDE
============================================================

run command: 
(/home/zakke/Android/Sdk/emulator/emulator -avd e2e_x86 -port 5554 -no-snapshot -gpu host > "$HOME/.android/e2e_x86.log" 2>&1 </dev/null &) && adb -s emulator-5554 wait-for-device && until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done && adb -s emulator-5554 shell wm size 720x1600 && adb -s emulator-5554 shell wm density 280 && echo "Emulator ready: GPU host, 720x1600, density 280"