#!/usr/bin/env python3
"""Makes a watch of a container of live.sh: watch.py <watch directory of asteroid-watch-manager> <build directory of its settings>"""
import pathlib, subprocess, sys

watch, settings = sys.argv[1:]
sys.path.insert(0, f"{watch}/packaged/tests")
import packages


def sh(command):
    subprocess.run(["sh", "-ec", command], check=True)


sh("useradd -m -u 1000 -s /bin/bash ceres && passwd -q -d ceres && mkdir -p /var/lib/systemd/linger /run/sshd /run/fresh/ssh && touch /var/lib/systemd/linger/ceres")
sh("groupadd -r watchman && useradd -r -M -d /var/lib/watchman -s /usr/libexec/watch-bridge -p '*' -g watchman watchman && mkdir /var/lib/watchman")
packages.setup_opkg()
packages.make("small")
packages.make("large", size=6_000_000)
sh(f"make -s -C {watch}/packaged BUILD=/tmp/packaged install && make -s -C {watch}/bridge BUILD=/tmp/bridge install")
sh(f"install -m 0755 {settings}/watch-settings /usr/libexec/watch-settings && ssh-keygen -qA")
pathlib.Path("/etc/ssh/sshd_config.d/60-keys.conf").write_text("AuthorizedKeysFile /run/fresh/ssh/%u\nPerSourcePenalties no\n")
sh("sh /usr/libexec/watch-bridge-setup start && systemctl restart user@1000.service && /usr/sbin/sshd -p 2222")
