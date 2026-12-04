#!/system/bin/sh
# Bash 和 PowerShell 安装入口共用同一套设备端升级流程。
set -eu
cd "${1:-/data/local/tmp}"
stage=${2:-.}
script=breeno2chatgpt.sh
dex=vdisplay.dex

test -s "$stage/$script.new"
sh -n "$stage/$script.new"
test -s "$stage/$dex.new"
chmod 755 "$stage/$script.new"
chmod 644 "$stage/$dex.new"
echo SYNTAX=OK

apply_install() {
    script_backup=0 dex_backup=0
    for file in "$script" "$dex"; do
        if [ -f "$file" ]; then
            cp -p "$file" "$file.bak.new"
            mv -f "$file.bak.new" "$file.bak"
            case "$file" in "$script") script_backup=1 ;; "$dex") dex_backup=1 ;; esac
        fi
    done

    restore() {
        if [ "$2" = 1 ]; then
            cp -p "$1.bak" "$1.restore" && mv -f "$1.restore" "$1"
        else
            mv -f "$1" "$stage/$1.new"
        fi
    }

    script_replaced=0 dex_replaced=0 new_started=0
    rollback() {
        rc=$?
        trap - EXIT HUP INT TERM
        [ "$rc" != 0 ] || return 0
        echo "升级失败，正在尝试恢复旧版本。" >&2
        if [ "$new_started" = 1 ]; then
            timeout -k 1 30 sh "$script" stop || echo "警告：未确认新守护已停止。" >&2
        fi
        restored=1
        if [ "$dex_replaced" = 1 ]; then restore "$dex" "$dex_backup" || restored=0; fi
        if [ "$script_replaced" = 1 ]; then restore "$script" "$script_backup" || restored=0; fi
        if [ "$restored" = 1 ] && [ "$script_backup" = 1 ]; then
            timeout -k 1 35 sh "$script" restart || restored=0
        fi
        if [ "$restored" != 1 ]; then echo "警告：回滚未完成，请检查 .bak 备份。" >&2; fi
        exit "$rc"
    }
    trap rollback EXIT
    trap 'exit 1' HUP INT TERM

    if [ "$script_backup" = 1 ] && ! timeout -k 1 30 sh "$script" stop; then
        echo "警告：旧版本停止失败，将继续升级。" >&2
    fi
    mv -f "$stage/$dex.new" "$dex"
    dex_replaced=1
    mv -f "$stage/$script.new" "$script"
    script_replaced=1
    new_started=1
    timeout -k 1 35 sh "$script" restart
    status=$(timeout -k 1 8 sh "$script" status)
    printf '%s\n' "$status"
    printf '%s\n' "$status" | grep -q '^STATUS=RUNNING '
    trap - EXIT HUP INT TERM
    if [ "$stage" != . ]; then
        rmdir "$stage" || echo "警告：无法清理设备暂存目录。" >&2
    fi
}

if [ "$stage" != . ]; then
    mkdir -p breeno2chatgpt.state
    { flock -x 7 && apply_install 7>&-; } 7>>breeno2chatgpt.state/install.lock
else
    apply_install
fi
