# Read the requested UTC window and bucket sysstat on the host to bound SSH traffic.
export LC_ALL=C
days=$1
case "$days" in 1|7|30) ;; *) exit 2 ;; esac
now=$(date +%s) || exit 1
start=$((now-days*86400))
printf '===META===\n'
if command -v sadf >/dev/null 2>&1; then
    printf 'sadf=1\n===SAMPLES===\n'
    {
        for dir in /var/log/sysstat /var/log/sa; do
            [ -d "$dir" ] || continue
            for file in "$dir"/sa[0-9][0-9] "$dir"/sa[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]; do
                [ -r "$file" ] || continue
                modified=$(stat -c %Y "$file" 2>/dev/null)
                [ -z "$modified" ] || [ "$modified" -ge "$start" ] || continue
                sadf -d -U "$file" -- -u 2>/dev/null
                sadf -d -U "$file" -- -r 2>/dev/null
                sadf -d -U "$file" -- -S 2>/dev/null
                sadf -d -U "$file" -- -q 2>/dev/null
            done
            break
        done
    } | awk -F';' -v start="$start" -v end="$now" -v width="$((days*600))" '
        /^#/ {stamp=cpu=idle=mem=swap=io=steal=load=0; for(i=1;i<=NF;i++){
            if($i=="timestamp")stamp=i; if($i=="CPU")cpu=i;
            if($i=="%idle")idle=i; if($i=="%memused")mem=i;
            if($i=="%swpused")swap=i; if($i=="%iowait")io=i;
            if($i=="%steal")steal=i; if($i=="ldavg-1")load=i
        } next}
        stamp && $stamp ~ /^[0-9]+$/ && $stamp>=start && $stamp<=end {
            b=int(($stamp-start)/width); when[b]=start+b*width;
            if(idle && (!cpu || $cpu=="all" || $cpu=="-1") && $idle ~ /^[0-9.]+$/) {cs[b]+=100-$idle; cn[b]++; peak("cpu",100-$idle);
                if(io)peak("iowait",$io); if(steal)peak("steal",$steal)}
            if(mem && $mem ~ /^[0-9.]+$/) {ms[b]+=$mem; mn[b]++; peak("memory",$mem)}
            if(swap)peak("swap",$swap); if(load)peak("load",$load)
        }
        function peak(k,v) { if(v ~ /^[0-9.]+$/ && (!(k in peaks) || v+0>peaks[k])) peaks[k]=v+0 }
        END {for(b in when) if(cn[b]||mn[b]) printf "%d|%s|%s\n",when[b],cn[b]?sprintf("%.2f",cs[b]/cn[b]):"",mn[b]?sprintf("%.2f",ms[b]/mn[b]):""; print "===PEAKS==="; for(k in peaks) print k "=" peaks[k]}'
else
    printf 'sadf=0\n===SAMPLES===\n'
fi
printf '===EVENTS===\n'
journalctl -p err --since "@$start" --no-pager -o short-iso -n 24 2>/dev/null | grep -E '^[0-9]{4}-' | cut -c1-400
printf '===BOOTS===\n'
last -x -F -n 6 -s "$(date -d "@$start" "+%Y-%m-%d %H:%M:%S")" reboot 2>/dev/null | grep '^reboot' || true
