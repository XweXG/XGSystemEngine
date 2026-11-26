#!/usr/bin/env bash
set -euo pipefail
install -d /etc/xse
install -m 755 xse_linux /usr/local/bin/xse_linux
install -m 644 xse.service /etc/systemd/system/xse.service
[ -f /etc/xse/allow.conf ] || install -m 644 allow.conf /etc/xse/allow.conf
systemctl daemon-reload
echo "已安装。启用：systemctl enable --now xse"
