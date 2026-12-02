LC_ALL=C sh -c '
echo "===SSH==="
SSHD_CFG=$(sshd -T 2>/dev/null || /usr/sbin/sshd -T 2>/dev/null || true)
if [ -z "$SSHD_CFG" ]; then
  SSHD_CFG=$(cat /etc/ssh/sshd_config /etc/ssh/sshd_config.d/*.conf 2>/dev/null | grep -vE "^[[:space:]]*(#|$)" || true)
fi
ROOT_LOGIN=$(echo "$SSHD_CFG" | grep -iE "^PermitRootLogin[[:space:]]+" | tail -n 1 | awk "{print \$2}")
PASS_AUTH=$(echo "$SSHD_CFG" | grep -iE "^PasswordAuthentication[[:space:]]+" | tail -n 1 | awk "{print \$2}")
SSH_PORT=$(echo "$SSHD_CFG" | grep -iE "^Port[[:space:]]+" | tail -n 1 | awk "{print \$2}")
echo "ROOT=${ROOT_LOGIN:-default}"
echo "PASS=${PASS_AUTH:-default}"
echo "PORT=${SSH_PORT:-22}"

echo "===F2B==="
if systemctl is-active --quiet fail2ban 2>/dev/null || pgrep -x fail2ban-server >/dev/null 2>&1; then
  echo "ACTIVE=1"
else
  echo "ACTIVE=0"
fi

echo "===FW==="
FW="none"
if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -qi "Status: active"; then
  FW="ufw"
elif systemctl is-active --quiet firewalld 2>/dev/null; then
  FW="firewalld"
elif systemctl is-active --quiet nftables 2>/dev/null; then
  FW="nftables"
elif iptables -L INPUT -n 2>/dev/null | grep -qE "DROP|REJECT"; then
  FW="iptables"
fi
echo "FW=$FW"

echo "===UPDATES==="
SEC_UPD=-1
if [ -x /usr/lib/update-notifier/apt-check ]; then
  SEC_UPD=$(/usr/lib/update-notifier/apt-check 2>&1 | cut -d";" -f2)
elif command -v apt-get >/dev/null 2>&1; then
  if LIST=$(apt-get -s upgrade 2>/dev/null); then SEC_UPD=$(printf "%s\n" "$LIST" | grep -i "^Inst " | grep -ic "security"); fi
elif command -v dnf >/dev/null 2>&1; then
  LIST=$(dnf -C check-update --security -q 2>/dev/null); RC=$?
  if [ "$RC" = 0 ] || [ "$RC" = 100 ]; then SEC_UPD=$(printf "%s\n" "$LIST" | grep -cE "^[a-zA-Z0-9]"); fi
fi
echo "SEC_UPD=$SEC_UPD"

echo "===SSL==="
if command -v openssl >/dev/null 2>&1; then
  for cert in /etc/letsencrypt/live/*/fullchain.pem /etc/nginx/ssl/*.pem /etc/nginx/ssl/*.crt /etc/ssl/private/*.crt; do
    [ -f "$cert" ] || continue
    END=$(openssl x509 -enddate -noout -in "$cert" 2>/dev/null | cut -d= -f2)
    SUBJ=$(openssl x509 -subject -noout -in "$cert" 2>/dev/null | sed -n "s/.*CN[[:space:]]*=[[:space:]]*//p" | cut -d/ -f1 | cut -d, -f1)
    if [ -n "$END" ]; then
      echo "$cert|$SUBJ|$END"
    fi
  done
fi
'
