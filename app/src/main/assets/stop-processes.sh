#!/system/bin/sh
# Arguments come from the app, never from a terminal command.
package=$1
app_uid=$2
app_pid=$3
cutoff=$4
scope=$5
tab_id=$6
# A missing or malformed tab selector must never turn into global cleanup.
case "$scope" in
    all) ;;
    ''|*[!0-9]*) exit 2 ;;
    *) [ "$scope" -gt 1 ] && [ -n "$tab_id" ] || exit 2 ;;
esac
prefix=/data/user/$((app_uid / 100000))/$package/files/usr
legacy=/data/data/$package/files/usr
# /data/data is an alias only for the primary Android user.
[ "$legacy" -ef "$prefix" ] || legacy=$prefix

# Strip through the last ')' because comm may contain spaces and parentheses.
# starttime is field 22, or 20 after stripping PID and comm.
read_start() {
    IFS= read -r stat < "$1/stat" || return 1
    set -- ${stat##*) }
    sid=$4
    start=${20}
    [ -n "$start" ] && [ "$start" -lt "$cutoff" ]
}

owned_process() {
    while read -r key real effective rest; do
        if [ "$key" = Uid: ]; then
            [ "$real" = "$effective" ] && { [ "$real" = "$app_uid" ] || [ "$real" = 0 ]; }
            return
        fi
    done < "$1/status"
    return 1
}

# Match complete NUL-delimited entries. Never signal an entire UID or process group.
matches=$(/system/bin/grep -slFzx -e "TERMUX_APP__PACKAGE_NAME=$package" \
    -e "PREFIX=$prefix" -e "PREFIX=$legacy" /proc/[0-9]*/environ)
set -f
survivors=
for file in $matches; do
    dir=${file%/*}
    pid=${dir##*/}
    [ "$pid" -gt 1 ] && [ "$pid" != "$app_pid" ] && [ "$pid" != "$$" ] || continue
    read_start "$dir" && owned_process "$dir" || continue
    # create_subprocess calls setsid(), so the SID is the shell PID even after
    # the shell dies. tsu strips the environment but normally keeps this SID.
    if [ "$scope" != all ] && [ "$sid" != "$scope" ]; then
        /system/bin/grep -qFzx "DROIDTERM_TAB_ID=$tab_id" "$file" || continue
    fi
    if /system/bin/grep -qFzx "TERMUX_APP__PACKAGE_NAME=$package" "$file"; then
        /system/bin/grep -qFzx "TERMUX_APP__UID=$app_uid" "$file" || continue
    else
        # tsu/sudo rebuild the environment with env -i. Require both a matching
        # PREFIX and a root executable inside this user's Termux installation.
        [ "$real" = 0 ] || continue
        exe=$(/system/bin/readlink "$dir/exe") || continue
        case "$exe" in
            "$prefix"/*|"$legacy"/*) ;;
            *) continue ;;
        esac
    fi
    original=$start
    read_start "$dir" && [ "$original" = "$start" ] || continue
    if kill -TERM "$pid"; then
        survivors="$survivors $pid:$start"
    fi
done
[ -n "$survivors" ] || exit 0
/system/bin/sleep 0.5
for entry in $survivors; do
    pid=${entry%:*}
    read_start "/proc/$pid" && [ "$start" = "${entry#*:}" ] && kill -KILL "$pid"
done
exit 0
