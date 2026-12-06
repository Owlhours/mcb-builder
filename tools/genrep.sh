#!/bin/bash
# genrep.sh <build> <tag> <n>: runs the build n times (MCB_SURV_DET, block dumps), each stopped after loadAll (gen1).
b=$1; tag=$2; n=$3
echo $b > /work/w/det/$tag.txt
for i in $(seq 1 $n); do
  r=det-$tag-$i; rm -rf /work/rows/survival/$r /work/tr/$r
  MCB_DETPROBE_DUMP=1 MCB_SURV_DET=1 CLASSES=${CLASSES:-/work/bin/svd5} /work/bot-det/tools/detjob.sh /work/w/det/$tag.txt $r 1800 ${XMX:-3g} > /dev/null 2>&1 &
  until [ -s /work/tr/$r/probe/$b.gen1.bin.gz ]; do sleep 2; done; sleep 4
  cp /work/w/tmp/err-$r.log /work/rows/survival/$r/err.log 2>/dev/null; pkill -f "^java.*$r "; wait
done
