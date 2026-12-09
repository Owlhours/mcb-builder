#!/bin/bash
# detjob.sh <list> <rung> [wall=1800] [xmx=3g]  (simsurv DET) survjob.sh for the determinism tests: stage-A switches
# (mobs off unless MOBS=1), restored terrain, MCB_DETRAND with AG (default /work/bin/detrand-det.jar), probes in
# /work/tr/<rung>/probe. Rows -> /work/rows/survival/<rung>/s0.0.tsv, traces -> /work/tr/<rung>/.
list=$1; rung=$2; wall=${3:-1800}; xmx=${4:-3g}
CL=${CLASSES:?CLASSES}
CP=$(/work/mcb-sim/harness/mc-classpath.sh)
export MCB_DETRAND=1 MCB_SURV_TERRAIN=/work/terrain
[ -z "$MOBS" ] && export MCB_SURV_NOMOBS=1
export MCB_STRAYBOX=1 MCB_EAT=1 MCB_TOOLS=1 MCB_SLEEP=1 MCB_LAVAGUARD=1 MCB_SNOWGUARD=1 MCB_CLEARSTOCK=1
AGJ=${AG:-/work/bin/detrand-det.jar}
d=/work/rows/survival/$rung; mkdir -p $d /work/w/tmp
out=$d/s0.0.tsv
tr=/work/tr/$rung; mkdir -p $tr
export MCB_DETPROBE=$tr/probe
cd /work/w
grep -v '^#' $list | awk 'NF{print $1}' | while read b; do
  cat $d/s0.*.tsv 2>/dev/null | grep -q "^$b	" && continue
  echo $b > /work/w/tmp/one-$rung.txt
  t0=$(date +%s)
  MCB_WORK=/work/w MCB_SEED=0 MCB_REPLAY=$tr /work/slots/slot.sh java -javaagent:$AGJ $JX -Xmx$xmx -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -cp "$CL:$CP" mcb.ladder.Ladder survival /work/w/tmp/one-$rung.txt $out $rung $wall > /work/w/tmp/err-$rung.log 2>&1
  rc=$?
  echo "$b rc=$rc $(( $(date +%s)-t0 ))s" >> $d/jobs.log
  if [ $rc != 0 ]; then grep -v 'INFO\|WARN' /work/w/tmp/err-$rung.log | tail -60 > $d/$b.fail; fi
  grep -h 'detrand' /work/w/tmp/err-$rung.log | sort | uniq -c > $d/agent.log
  for u in /work/w/tmp/universe-*; do [ -e "$u" ] || continue; live=; for p in $(echo "${u##*/}" | tr -c '0-9\n' ' '); do kill -0 "$p" 2>/dev/null && live=1; done; [ -n "$live" ] || rm -rf "$u"; done
done
rm -f /work/w/tmp/one-$rung.txt
