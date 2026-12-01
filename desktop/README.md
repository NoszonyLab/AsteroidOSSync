# Asteroid Desk

The watch from a Linux computer, over SSH: settings, watchfaces, wallpapers and apps, with the screens of the phone's app.
The watch needs `watch-bridge` of [asteroid-watch-manager](https://github.com/NoszonyLab/asteroid-watch-manager).

The app uses `ssh`, `ssh-agent`, `ssh-keygen` and `ssh-keyscan` of the system, and nothing of the user's own SSH configuration. Its key is made here and kept
in the keyring of the desktop (`secret-tool`). **Whoever has that key installs packages on the watch, whose scripts run as root.**

Pairing: the key goes to the watch by the phone (Settings, SSH), for the account `watchman`; the fingerprint that the watch shows is typed in here.

```sh
./gradlew :desktop:run
./gradlew :desktop:test
desktop/live/live.sh …   # against the services of the watch and a real sshd, in a container
```
