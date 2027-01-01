#!/bin/bash
# 팀원 RDS 접속용 SSH 터널 계정(dbtunnel)을 만들거나 공개키 목록을 바꾼다 (#144). root로 실행한다.
#
# 사용법: setup_db_tunnel.sh <RDS 주소> <공개키 파일>
#   공개키 파일: 한 줄에 한 사람 "ssh-ed25519 AAAA... 이름". 이 파일 내용이 곧 전체 목록이라,
#   빼고 다시 실행하면 그 사람은 새로 접속할 수 없다. 빈 파일이면 모두 회수된다.
#
# dbtunnel은 셸이 없고 RDS 3306으로 가는 터널만 열 수 있다. 셸을 주면 서버 역할로 비밀값을 읽을 수 있다.
set -euo pipefail

TUNNEL_USER=dbtunnel
KEYS_FILE=/etc/ssh/dbtunnel_authorized_keys
SSHD_CONF=/etc/ssh/sshd_config.d/10-dbtunnel.conf

die() { echo "오류: $*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || die "root로 실행하세요"
[ $# -eq 2 ] || die "사용법: $0 <RDS 주소> <공개키 파일>"
db_host="$1"
keys_src="$2"
[[ "$db_host" =~ ^[A-Za-z0-9.-]+$ ]] || die "RDS 주소 형식이 아닙니다"
[ -f "$keys_src" ] || die "공개키 파일이 없습니다: $keys_src"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# 공개키만 받는다. 줄 맨 앞이 키 종류여야 해서 command= 같은 옵션이나 개인키는 걸러진다
tr -d '\r' <"$keys_src" | sed '/^[[:space:]]*$/d' >"$work/keys"
while IFS= read -r line; do
  [[ "$line" =~ ^(ssh-ed25519|ssh-rsa|ecdsa-sha2-nistp256)\ [A-Za-z0-9+/=]+(\ .*)?$ ]] ||
    die "공개키가 아닌 줄이 있습니다 (.pub 파일 내용만 넣으세요)"
  ssh-keygen -l -f /dev/stdin <<<"$line" >/dev/null || die "읽을 수 없는 공개키가 있습니다"
done <"$work/keys"

if ! id "$TUNNEL_USER" >/dev/null 2>&1; then
  useradd --system --no-create-home --home-dir / --shell /sbin/nologin "$TUNNEL_USER"
fi

# 계정이 스스로 키를 바꿀 수 없게 root 소유로 둔다
install -m 644 -o root -g root "$work/keys" "$KEYS_FILE"

cat >"$work/conf" <<EOF
# setup_db_tunnel.sh가 만든다. 직접 고치지 않는다 (#144)
# 22번이 모든 IP에 열려 있어 이 계정의 공개키 로그인만 받는다. 서버 관리는 SSM으로 한다
AllowUsers $TUNNEL_USER
PasswordAuthentication no
KbdInteractiveAuthentication no
MaxAuthTries 3
LoginGraceTime 20

Match User $TUNNEL_USER
    AuthenticationMethods publickey
    AuthorizedKeysFile $KEYS_FILE
    AuthorizedKeysCommand none
    AllowTcpForwarding local
    PermitOpen $db_host:3306
    AllowStreamLocalForwarding no
    AllowAgentForwarding no
    X11Forwarding no
    PermitTunnel no
    PermitTTY no
    PermitUserRC no
    ForceCommand /sbin/nologin
EOF

# 설정이 틀리면 원래대로 돌리고 sshd를 건드리지 않는다
[ ! -f "$SSHD_CONF" ] || cp -p "$SSHD_CONF" "$work/conf.old"
install -m 600 -o root -g root "$work/conf" "$SSHD_CONF"
if ! sshd -t; then
  if [ -f "$work/conf.old" ]; then cp -p "$work/conf.old" "$SSHD_CONF"; else rm -f "$SSHD_CONF"; fi
  die "sshd 설정 검사에 실패해 되돌렸습니다"
fi

# 적용된 값 확인: 다른 설정에 가려지면 제한이 조용히 풀린다
effective="$(sshd -T -C "user=$TUNNEL_USER,host=localhost,addr=127.0.0.1")"
for want in "allowusers $TUNNEL_USER" "passwordauthentication no" "kbdinteractiveauthentication no" \
  "allowtcpforwarding local" "permitopen $db_host:3306" "forcecommand /sbin/nologin" "permittty no"; do
  grep -qixF "$want" <<<"$effective" || die "적용되지 않은 설정이 있습니다: $want"
done

systemctl reload sshd
echo "완료: 등록된 공개키 $(wc -l <"$KEYS_FILE")개"
