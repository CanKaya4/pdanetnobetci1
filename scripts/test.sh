#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh
rm -rf build/engine-classes
mkdir -p build/engine-classes build/reports
# Compile both engine and the loopback-only fixture afresh; fixture is excluded from APK.
find engine/src engine/test -name '*.java' -print0 | xargs -0 javac --release 8 -Xlint:all,-options -Werror -d build/engine-classes
java -cp build/engine-classes io.tethermax.engine.RelayDnsTest
java -cp build/engine-classes io.tethermax.engine.DnsOverHttpsTest
java -cp build/engine-classes io.tethermax.engine.RelayFaultTest
java -cp build/engine-classes io.tethermax.engine.RelayLifecycleTest
java -cp build/engine-classes io.tethermax.engine.GamingAssistTest
java -cp build/engine-classes io.tethermax.engine.RelayGamingTest
java -cp build/engine-classes io.tethermax.engine.PathProbeTest
java -cp build/engine-classes io.tethermax.engine.PathHealthTest
java -cp build/engine-classes io.tethermax.engine.UploadHealthTest
java -cp build/engine-classes io.tethermax.engine.RelayUploadHealthTest
export TETHERMAX_TEST_CLASSES="$PWD/build/engine-classes"
javac --release 8 -Xlint:all,-options -Werror -d build/engine-classes android/src/io/tethermax/app/ServiceState.java android/test/io/tethermax/app/ServiceStateTest.java
java -cp build/engine-classes io.tethermax.app.ServiceStateTest
javac --release 8 -Xlint:all,-options -Werror -d build/engine-classes android/src/io/tethermax/app/SmartLinkPolicy.java android/test/io/tethermax/app/SmartLinkPolicyTest.java
java -cp build/engine-classes io.tethermax.app.SmartLinkPolicyTest
javac --release 8 -Xlint:all,-options -Werror -d build/engine-classes android/src/io/tethermax/app/PositionFeedback.java android/test/io/tethermax/app/PositionFeedbackTest.java
java -cp build/engine-classes io.tethermax.app.PositionFeedbackTest
javac --release 8 -Xlint:all,-options -Werror -d build/engine-classes android/src/io/tethermax/app/HostLease.java android/src/io/tethermax/app/PositionQuality.java android/test/io/tethermax/app/HostLeaseTest.java android/test/io/tethermax/app/PositionQualityTest.java
java -cp build/engine-classes io.tethermax.app.HostLeaseTest
java -cp build/engine-classes io.tethermax.app.PositionQualityTest
javac --release 8 -Xlint:all,-options -Werror -d build/engine-classes android/src/io/tethermax/app/GuardianPolicy.java android/src/io/tethermax/app/SampleHistory.java android/test/io/tethermax/app/GuardianPolicyTest.java android/test/io/tethermax/app/SampleHistoryTest.java
java -cp build/engine-classes io.tethermax.app.GuardianPolicyTest
java -cp build/engine-classes io.tethermax.app.SampleHistoryTest
javac --release 8 -Xlint:all,-options -Werror -d build/engine-classes android/src/io/tethermax/app/UsageMeter.java android/test/io/tethermax/app/UsageMeterTest.java
java -cp build/engine-classes io.tethermax.app.UsageMeterTest
if command -v cygpath >/dev/null; then
 export TETHERMAX_TEST_CLASSES="$(cygpath -w "$PWD/build/engine-classes")"
fi
cd host
go vet ./...
go test -race -count=1 -v ./... 2>&1 | tee ../build/reports/go-test.txt
