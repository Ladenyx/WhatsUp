#!/bin/sh
# Launch the real User login + U-DLG-04 using the explicitly exported local demo snapshot.
set -eu
cd "$(dirname "$0")/../.."
snapshot=src/user/target/spam-local.json
if [ ! -s "$snapshot" ]; then
    echo 'Run the opt-in spam seed, then sh script/manual/export-spam-demo.sh first.' >&2
    exit 1
fi
./mvnw -q -pl src/user dependency:build-classpath -Dmdep.outputFile=target/spam-classpath.txt
exec java --enable-native-access=ALL-UNNAMED \
    -cp "src/user/target/classes:$(cat src/user/target/spam-classpath.txt)" \
    script/SpamReportManual.java "$snapshot"
