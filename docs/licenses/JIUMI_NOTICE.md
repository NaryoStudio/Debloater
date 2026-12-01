# Jiumi listener compatibility reference

The AppOps listener registration and callback-layout compatibility in `BehaviorLive.kt` and `LiveNote.kt` are adapted with reference to [Jiumi](https://github.com/ybblab/Jiumi), commit ba27a408601dafdcd3af55181861536fd18af4b6.

Copyright 2026 ybblab. Licensed under the Apache License, Version 2.0. A copy is included in [JIUMI_LICENSE](JIUMI_LICENSE).

Debloater changes: selected-package filtering, bounded in-memory queues, commit-before-ack replay, persistent source labels, unknown app-state handling, snapshot fallback and local presentation. No Jiumi binaries, ADB pairing library or artwork are bundled.
