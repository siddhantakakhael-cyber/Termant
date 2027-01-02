#!/bin/bash
# gvoice: the voice call's line inside Ubuntu — the server the app started,
# an incoming ring, its miss at 5 s, the retry it books for 3 minutes later,
# and the transcript the page keeps.
out=/root/gv10.txt
: > $out
base=http://127.0.0.1:8765

ping=$(curl -s --max-time 5 $base/ping)
echo "gv-ping=$ping" >> $out

cfg=$(curl -s --max-time 5 $base/config)
echo "$cfg" | grep -q '"model": *"gemini-3.1-flash-live-preview"' && echo "gv-model=yes" >> $out
echo "$cfg" | grep -q '"key": *""' && echo "gv-no-key=yes" >> $out
echo "$cfg" | grep -q '"instruction"' && echo "gv-instruction=yes" >> $out

# the ring while the app is in front: the call screen shows itself over the
# terminal, the ring misses at 5 s, and the miss books the retry
curl -s --max-time 5 "$base/ring?t=citest&miss=5" > /dev/null
sleep 12
state=$(curl -s --max-time 5 $base/state)
echo "gv-state=$state" >> $out
echo "$state" | grep -q '"missed": *true' && echo "gv-missed=yes" >> $out
echo "$state" | grep -q '"retry": *true' && echo "gv-retry=yes" >> $out
echo "$state" | grep -q '"declined": *false' && echo "gv-not-declined=yes" >> $out

# the retry must not outlive the test
curl -s --max-time 5 -X POST $base/cancel > /dev/null
sleep 1
state2=$(curl -s --max-time 5 $base/state)
echo "$state2" | grep -q '"retry": *false' && echo "gv-cancel=yes" >> $out

# an explicit decline: the user tapped Decline, so no retry may be booked
curl -s --max-time 5 "$base/ring?t=declinetest&miss=5" > /dev/null
sleep 1
curl -s --max-time 5 -X POST $base/declined > /dev/null
sleep 1
state3=$(curl -s --max-time 5 $base/state)
echo "$state3" | grep -q '"declined": *true' && echo "gv-declined=yes" >> $out
echo "$state3" | grep -q '"retry": *false' && echo "gv-no-retry-on-decline=yes" >> $out

# the transcript the page writes into the server's own folder
curl -s --max-time 5 -X POST "$base/said?who=me&text=ci+test" > /dev/null
grep -q 'ME: ci test' /usr/local/lib/termant/gvoice/transcript.txt && echo "gv-transcript=yes" >> $out

echo TERMANT-TEST-END >> $out
