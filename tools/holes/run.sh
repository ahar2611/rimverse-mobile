#!/bin/bash
# A download that is cut off, and what the next one makes of it.
ALL=$PWD/tools/holes/build/all; W=$PWD/w
run() { java -cp "$ALL/*" com.rimdroid.Holes "$@" 2>&1; }
mkdir -p $W/a
echo "== 1. the first try, cut off when the library has written the first part down as installed"
java -cp "$ALL/*" com.rimdroid.Holes plain $W/a > $W/1.log 2>&1 &
P=$!
for k in $(seq 1 2400); do
  if grep -q 4030636686672900410 $W/a/.DepotDownloader/depot.config 2>/dev/null; then echo "installed after $((k / 5)) s, it says"; break; fi
  kill -0 $P 2>/dev/null || break
  sleep 0.2
done
sleep ${CUT:-2}; kill -9 $P && echo "cut off"; wait $P 2>/dev/null
tail -n 12 $W/1.log; cat $W/a/.DepotDownloader/depot.config; echo; du -sh --apparent-size $W/a; du -sh $W/a
run count $W/a
cp -a --sparse=always $W/a $W/b
echo; echo "== 2. the next try, as the app does it now"
run plain $W/a; run count $W/a
echo; echo "== 3. the next try, with the library's notes gone first"
run forget $W/b; run count $W/b
