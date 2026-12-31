# Business Rules — the executable specification index

Stage 1 of [`docs/plans/TESTING-INFRASTRUCTURE-PLAN.md`](../plans/TESTING-INFRASTRUCTURE-PLAN.md) (stream TQ).

Each rule says what the application must do, where the code enforces it, and which tests prove it. The traceability table is
[`TEST-MATRIX.md`](TEST-MATRIX.md), generated from this file by `python tools/testing/build_matrix.py`. The ranked gaps are in
[`TESTING-GAPS.md`](TESTING-GAPS.md). `python tools/testing/check_matrix.py` checks that every cited file, line and test function exists.

## How to read a rule

- **Enforced at:** `path:line` of the code that keeps the rule (checked to exist).
- **Tests:** `path#function` of each test that proves it (checked to exist), or `TEST-BACKLOG:<ID>` for a device test.
- **Status:**
  - `COVERED`: a test exists and its assertions would fail if the rule were broken (judged by reading the test).
  - `WEAK`: a test exists but would still pass if the rule were broken; the reason is given.
  - `NONE`: no automated test.
  - `AMBIGUOUS`: the docs and code disagree; see §Ambiguities. The behaviour is characterised, not approved.
  - `WRITTEN`: a new test was written on this branch but **has not run yet** (see "Not run" below).
  - `OBSOLETE`: the rule was retired; the reason is given.
- **Mutation:** the result of breaking the enforcing line and running the named test. `not run` means no mutation was done.
- **Last verified:** the commit and date of the last run that executed the cited tests, with its result.

## Verification note (updated 2026-12-13)

- **Stage 1 build & mutation gate passed (2026-12-13, after merging `dev` `d1350707`):** all 8 previously `WRITTEN` tests + `MasterBackupScriptContractTest` (`MTEN-R-014`) + moved `SourceIdentityTest` (`XFER-R-005`) + moved `GroupProofSessionsTest` (`TRUST-R-009`) + `DesktopWholeFileIntegrityTest` (`XFER-R-004`) compiled, passed, and caught their recorded mutations (`0` `NONE`, `0` `WEAK`, `0` `WRITTEN` rules remain across all 156 rules). `FlashPathSanitizerPropertyTest` uncovered and fixed `ERROR-1158`.
- **Reconciled & locally verified `dev` (`d1350707`) multi-tenant fixes:** `MTEN-R-014..017`, `OJR-R-014`, `LOGO-R-005`, and `OJR-R-015` (kept `AMBIGUOUS` pending A-4 confirmation) all ran and passed locally on `feature/test-infrastructure` (`:server:master:test` 158/0/0, `:server:identity:test` 73/0/0, `:server:admin:test` 223/0/0, `:server:test --tests *OrgJoinRoutesTest*` 12/0/0, `:core:enterprise:jvmTest` 381/0/0).
- **Existing Stage 0 rules:** tests not re-run in the 2026-12-13 session still quote the Stage 0 baseline (`7e7c9b9c`, 2026-12-10, 11,357 tests, 0 failures) and `Mutation: not run`.

## Priority

`P0` security or data loss, `P1` wrong state or wrong user message, `P2` cosmetic (plan §5 Stage 1 task 5).

---

## SEC — Crypto primitives, sealing, key storage

### SEC-R-001 — An E2E frame is AES-256-GCM with a fresh random 12-byte nonce and an AAD bound to the protocol version

- **Priority:** P0
- **Area / module:** security / `:core:security`
- **Source of the requirement:** docs/security.md (E2E frames); `E2eFrameCodec` KDoc
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodec.kt:66`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodec.kt:52`
- **Preconditions:** a 32-byte session key
- **Input:** a payload string
- **Expected output / state change:** `nonce(12) || ciphertext+tag(16)`; two encryptions of the same payload differ
- **Prohibited:** a reused nonce; a frame without the AAD
- **Failure conditions:** a key that is not 32 bytes is refused by `require`
- **Boundaries:** empty plaintext gives exactly 28 bytes
- **Tests:** `core/security/src/androidHostTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTest.kt#nonces are random per encryption - same plaintext yields different frames`, `core/security/src/androidHostTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTest.kt#frame layout is nonce followed by ciphertext`, `core/security/src/androidHostTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTest.kt#oversized session keys are rejected`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecEmptyPlaintextTest.kt#an empty plaintext round-trips in exactly nonce plus tag bytes`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTagBindingTest.kt#a frame sealed under the documented AAD opens`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTagBindingTest.kt#a frame sealed with no AAD does not open`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTagBindingTest.kt#two encryptions of the same payload use different nonces on every target`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** CAUGHT (`E2eFrameCodec.aad()` returning `ByteArray(0)` failed 2/5 in `E2eFrameCodecTagBindingTest`)
- **Last verified:** 2026-12-13, PASS (`:core:security:jvmTest` 199/0/0, 2 Windows-only DPAPI skips; `:core:security:testAndroidHostTest` 286/0/0)

### SEC-R-002 — A tampered, truncated or wrong-key E2E frame never decrypts; the wire form fails closed with null

- **Priority:** P0
- **Area / module:** security / `:core:security`
- **Source of the requirement:** docs/security.md; ADR-351 (a frame without a session key is negative-acked, not read)
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodec.kt:88`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodec.kt:115`
- **Preconditions:** a frame produced by `encrypt`
- **Input:** the frame with a flipped byte, a cut tail, another key, or a non-`FLASH_SEC` text
- **Expected output / state change:** `decrypt` throws; `decryptWireFrame` returns `null`
- **Prohibited:** returning any plaintext, even partial
- **Failure conditions:** a frame shorter than nonce + tag is refused by the length guard
- **Boundaries:** a frame of exactly 28 bytes reaches authentication
- **Tests:** `core/security/src/androidHostTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTest.kt#tampered ciphertext throws AEADBadTagException`, `core/security/src/androidHostTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTest.kt#tampered nonce throws AEADBadTagException`, `core/security/src/androidHostTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTest.kt#wire frame decrypt on tampered frame fails closed returning null`, `core/security/src/androidHostTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTest.kt#wire frame decrypt with wrong key fails closed returning null`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecEmptyPlaintextTest.kt#a frame below nonce plus tag is rejected as too short`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTagBindingTest.kt#a frame sealed under another protocol version AAD does not open`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/crypto/E2eFrameCodecTagBindingTest.kt#the wire form of a frame with the wrong AAD fails closed with null`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** CAUGHT (`E2eFrameCodec.aad()` returning `ByteArray(0)` failed 2/5 in `E2eFrameCodecTagBindingTest`)
- **Last verified:** 2026-12-13, PASS (`:core:security:jvmTest` 199/0/0, 2 Windows-only DPAPI skips; `:core:security:testAndroidHostTest` 286/0/0)

### SEC-R-003 — A hub file chunk is sealed with a nonce of prefix‖index and an AAD binding file id, index, chunk count and length

- **Priority:** P0
- **Area / module:** security / `:core:security`
- **Source of the requirement:** ADR-215; docs/protocol.md "Hub files API"
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealing.kt:170`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealing.kt:172`
- **Preconditions:** a `HubFileKey` and a `HubFileLayout`
- **Input:** chunk `i` of file `f`
- **Expected output / state change:** the sealed bytes match the golden vectors; resealing the same chunk gives the same bytes (resume)
- **Prohibited:** a chunk that opens under another file id, index, layout or key
- **Failure conditions:** `openChunk` returns null, never throws
- **Boundaries:** the last short chunk; a 50 MB file fits the 50 MB limit once tags are allowed
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealingTest.kt#sealingMatchesTheIndependentGoldenVectors`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealingTest.kt#aChunkThatWasTamperedMovedOrCutDoesNotOpen`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealingTest.kt#aDifferentKeyCannotOpenAChunk`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealingTest.kt#resealingIsDeterministicSoAResumedUploadRepeatsItsBytes`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealingTest.kt#theLayoutBoundariesAreExact`
- **Category:** unit, security, contract
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SEC-R-004 — A hub file key never appears in `toString` and malformed key text decodes to null, never a throw

- **Priority:** P0
- **Area / module:** security / `:core:security`
- **Source of the requirement:** AGENTS.md §24 (never log secrets); ADR-215
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealing.kt:34`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealing.kt:46`
- **Preconditions:** none
- **Input:** a generated key; garbage strings
- **Expected output / state change:** `toString()` is `HubFileKey(redacted)`; `decode(garbage)` is null
- **Prohibited:** key bytes in logs or exceptions
- **Failure conditions:** none
- **Boundaries:** wrong prefix, wrong length, bad Base64
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileSealingTest.kt#malformedKeyTextsAreNullNeverAThrow`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileKeyRedactionTest.kt#the key text never appears in toString`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/enterprise/HubFileKeyRedactionTest.kt#a decoded key is redacted the same way`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** CAUGHT (`HubFileKey.toString()` returning `encode()` failed 2/2 in `HubFileKeyRedactionTest`)
- **Last verified:** 2026-12-13, PASS (`:core:security:jvmTest` 199/0/0, 2 Windows-only DPAPI skips; `:core:security:testAndroidHostTest` 286/0/0)

### SEC-R-005 — The pairing v2 code is commit-then-reveal, role-ordered and covers both TLS identities and both ephemeral keys

- **Priority:** P0
- **Area / module:** security / `:core:security`
- **Source of the requirement:** ADR-042
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/PairingV2.kt:55`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/PairingV2.kt:65`
- **Preconditions:** both sides hold the peer's TLS fingerprint and ephemeral public key
- **Input:** commitments, nonces, fingerprints, keys
- **Expected output / state change:** a deterministic six-digit code; a commitment opens only with its own nonce, identity and key
- **Prohibited:** a symmetric code (A,B) = (B,A); a field-boundary shift giving the same code
- **Failure conditions:** `commitMatches` false
- **Boundaries:** every input byte changes the code
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingV2Test.kt#codeCoversEveryInput`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingV2Test.kt#codeIsRoleOrdered_notSymmetric`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingV2Test.kt#lengthPrefixingPreventsFieldBoundaryShifts`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingV2Test.kt#commitmentOpensOnlyWithTheCommittedNonceIdentityAndKey`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingV2Test.kt#noncesAreFreshAndFullLength`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SEC-R-006 — A pinned identity comparison ignores formatting only (case, colons, spaces)

- **Priority:** P0
- **Area / module:** security / `:core:security`
- **Source of the requirement:** ADR-042
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/PairingV2.kt:90`
- **Preconditions:** a stored pin
- **Input:** a claimed fingerprint in another format, or one that differs in a digit
- **Expected output / state change:** formatting differences match; any digit difference does not; a null pin does not match
- **Prohibited:** prefix or substring matching
- **Failure conditions:** false
- **Boundaries:** empty strings
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingV2Test.kt#pinnedIdentityComparisonNormalisesFormattingButNothingElse`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SEC-R-007 — The desktop identity vault opens only with its own master key; a tampered or short blob throws and never returns junk

- **Priority:** P0
- **Area / module:** security / `:core:security` (JVM)
- **Source of the requirement:** docs/security.md (desktop key storage); ADR-132 (DPAPI on Windows)
- **Enforced at:** `core/security/src/jvmMain/kotlin/com/transfer/flash/core/security/identity/KeyFileVault.kt:144`, `core/security/src/jvmMain/kotlin/com/transfer/flash/core/security/identity/KeyFileVault.kt:165`
- **Preconditions:** a vault key file
- **Input:** a protected blob, altered or from another key
- **Expected output / state change:** round trip restores the bytes; altered or foreign blobs throw; a missing key file is not created by `unprotect`
- **Prohibited:** plain bytes inside the blob; a key file readable by others (POSIX)
- **Failure conditions:** exception
- **Boundaries:** a blob shorter than the header
- **Tests:** `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/identity/KeyFileVaultTest.kt#round-trips and does not leave the plain bytes in the blob`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/identity/KeyFileVaultTest.kt#a tampered blob throws and never returns junk`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/identity/KeyFileVaultTest.kt#a blob from another master key does not open`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/identity/KeyFileVaultTest.kt#unprotect with a missing key file throws and does not create one`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/identity/KeyFileVaultTest.kt#master key file is owner-only on a POSIX file system and holds 32 bytes`
- **Category:** unit, security
- **Status:** COVERED
- **Note:** the POSIX owner-only test is skipped on Windows (TESTING-GAPS §2); it runs only on Linux CI.
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0; POSIX test skipped)

### SEC-R-008 — The hub sealing private key is stored only through the vault, and a key that cannot be protected is never written

- **Priority:** P0
- **Area / module:** security / `:core:security` (JVM)
- **Source of the requirement:** ERROR-1105; docs/security.md
- **Enforced at:** `core/security/src/jvmMain/kotlin/com/transfer/flash/core/security/enterprise/FileHubSealingKeyStore.kt:41`
- **Preconditions:** a vault
- **Input:** save, restart, tamper, foreign vault
- **Expected output / state change:** the same key after restart; the file contains neither key in plain; a foreign vault cannot open it
- **Prohibited:** a temporary file left behind; a plain write when protection fails
- **Failure conditions:** load returns an unreadable marker, the file is kept
- **Boundaries:** clear then save again
- **Tests:** `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/enterprise/FileHubSealingKeyStoreTest.kt#aSavedKeyComesBackAfterARestartAndIsTheSameKey`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/enterprise/FileHubSealingKeyStoreTest.kt#theFileOnDiskDoesNotContainThePrivateKeyOrThePublicKey`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/enterprise/FileHubSealingKeyStoreTest.kt#aKeyThatCannotBeProtectedIsNotWrittenAtAll`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/enterprise/FileHubSealingKeyStoreTest.kt#noTemporaryFilesAreLeftBehind`
- **Category:** unit, security, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SEC-R-009 — A hub sealing key is stored before it is published, and a retired key is never sent again

- **Priority:** P0
- **Area / module:** security / `:core:enterprise`
- **Source of the requirement:** ADR-386; ERROR-1105
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubSealingKeyManager.kt:174`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubSealingKeyManager.kt:107`
- **Preconditions:** an enrolment
- **Input:** publish rounds, a store failure, a `retired` answer, rate limits, offline
- **Expected output / state change:** the same key republished on repeat rounds; a new key only after `retired`; backoff bounded
- **Prohibited:** publishing a key that was not stored; making a key without an enrolment
- **Failure conditions:** refusal shown, not retried in a loop
- **Boundaries:** a hub that keeps answering retired stops after a few keys
- **Tests:** `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSealingKeyManagerTest.kt#theKeyIsStoredBeforeItIsPublishedAndAKeyThatCannotBeStoredIsNeverPublished`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSealingKeyManagerTest.kt#aKeyTheHubRetiredIsReplacedByANewOneAndNeverSentAgain`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSealingKeyManagerTest.kt#aHubThatKeepsAnsweringRetiredStopsAfterAFewNewKeysAndRetriesLater`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSealingKeyManagerTest.kt#withoutAnEnrolmentNothingIsCreatedOrPublished`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSealingKeyManagerTest.kt#theBackoffNeverExceedsItsCeiling`
- **Category:** unit, state-machine, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SEC-R-010 — A group proof is bound to the TLS session fingerprint, the group id and the epoch, and is one-shot

- **Priority:** P0
- **Area / module:** security / `:core:security` group
- **Source of the requirement:** GM-3; docs/security.md §10
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/group/GroupProof.kt:201`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/group/GroupProof.kt:314`
- **Preconditions:** both sides hold the group secret for the epoch
- **Input:** a proof relayed through a third party, reflected, replayed, for another epoch or group
- **Expected output / state change:** only the direct mutual proof succeeds
- **Prohibited:** a relayed (MITM) proof passing; reusing a transcript
- **Failure conditions:** verification false
- **Boundaries:** wrong epoch by one
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#endToEndMutualProofSucceeds`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#relayMitmFailsProofDueToDifferentTlsFingerprints`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#reflectionAttackFails`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#replayAttackFails`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#wrongEpochFails`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#wrongGroupIdFails`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#oneShotEnforcement`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#aChallengeForAnotherGroupOrEpochOrWithACutFieldEndsTheProof`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#aProofForAnotherGroupOrEpochOrWithACutCodeIsRefusedAndEndsTheProof`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#aHelloWithACutNonceIsRefused`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#aProofCannotStartWithoutAGroupAnEpochAndFullLengthKeys`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTest.kt#printingAProofMessageShowsNeitherItsNonceNorItsCode`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** CAUGHT (leaving out the group and round check failed one on each side; accepting round 0 failed one; going on after a cut nonce failed one; printing the code failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)
### SEC-R-011 — A proof of the group key counts once: after a wrong answer or a finished proof every further call is refused

- **Priority:** P0
- **Area / module:** groups / `:core:security`
- **Source of the requirement:** SIGNED-GROUPS plan
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/group/GroupProof.kt:202`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/group/GroupProof.kt:315`
- **Preconditions:** —
- **Input:** both sides in each of their 4 states with every call, right and wrong
- **Expected output / state change:** the written table; anything else is refused and changes nothing
- **Prohibited:** a second try on the same connection; a proof without a greeting
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTransitionTableTest.kt#theSideThatStartsAnswersEveryCallAsWrittenHere`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTransitionTableTest.kt#theSideThatAnswersDoesSoAsWrittenHere`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupProofTransitionTableTest.kt#theRightProofAfterAWrongOneDoesNotCount`
- **Category:** state machine, security
- **Status:** COVERED
- **Mutation:** CAUGHT (allowing a second try failed two; accepting a challenge after the end failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## TRUST — Pairing, trust tiers, capability policy

### TRUST-R-001 — Push-to-talk needs a PAIRED peer; an ORG colleague is never enough

- **Priority:** P0
- **Area / module:** trust / `:core:messaging`
- **Source of the requirement:** ORGT-U25; Plan B B2.2 (PTT plays audio immediately)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicy.kt:21`
- **Preconditions:** none
- **Input:** (paired, org) in all four combinations
- **Expected output / state change:** true only when paired
- **Prohibited:** ORG-only peers transmitting PTT audio
- **Failure conditions:** false
- **Boundaries:** paired and org both true
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicyTest.kt#ORGT_U25_push_to_talk_strictly_requires_paired`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicyTest.kt#ORGT_MUTATION_3_mayPushToTalk_failsIfWidenedToPermitOrg`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run in TQ; the test's own name records an earlier mutation (ORGT_MUTATION_3)
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### TRUST-R-002 — Chat, reactions and rings are allowed for PAIRED or ORG peers and refused for strangers

- **Priority:** P0
- **Area / module:** trust / `:core:messaging`
- **Source of the requirement:** ORGT-U25
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicy.kt:12`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicy.kt:15`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicy.kt:18`
- **Preconditions:** none
- **Input:** (paired, org) in all four combinations
- **Expected output / state change:** true unless both are false
- **Prohibited:** a stranger chatting or ringing
- **Failure conditions:** false
- **Boundaries:** both false
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicyTest.kt#ORGT_U25_parameterised_policy_matrix_across_all_capabilities`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### TRUST-R-003 — Creating a group, adding a member, administering a group, serving the swarm and vouching need a PAIRED peer

- **Priority:** P0
- **Area / module:** trust / `:core:messaging`
- **Source of the requirement:** ORGT-U25; ADR-044
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicy.kt:24`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicy.kt:30`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicy.kt:36`
- **Preconditions:** none
- **Input:** (paired, org) in all four combinations
- **Expected output / state change:** true only when paired
- **Prohibited:** an ORG-only peer administering a local group or vouching a key
- **Failure conditions:** false
- **Boundaries:** org true, paired false
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicyTest.kt#ORGT_U25_group_creation_and_admin_strictly_requires_paired`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/PeerTrustPolicyTest.kt#ORGT_U25_parameterised_policy_matrix_across_all_capabilities`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### TRUST-R-004 — At most 24 concurrent sessions are admitted; the 25th is refused

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** ADR-057
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/resilience/SessionHardeningPolicy.kt:59`
- **Preconditions:** a default policy
- **Input:** active session counts 23, 24, 25
- **Expected output / state change:** accept below 24, refuse at 24
- **Prohibited:** an unbounded session table
- **Failure conditions:** the session is disconnected "Session not admitted"
- **Boundaries:** exactly 24
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/SessionHardeningPolicyTest.kt#admission allows up to limit and rejects beyond`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/SessionHardeningPolicyTest.kt#default concurrency limit is the documented value 24 (ADR-057)`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### TRUST-R-005 — A duplicate session to the same peer keeps the better transport; a tie keeps the existing one

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** ADR-057; `SessionHardeningPolicy` KDoc
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/resilience/SessionHardeningPolicy.kt:66`
- **Preconditions:** a live session
- **Input:** a second session over LAN, Wi-Fi Direct or unknown
- **Expected output / state change:** lower rank wins; a tie or a worse path keeps the existing session; unknown never wins
- **Prohibited:** flapping between equal sessions
- **Failure conditions:** the loser is closed
- **Boundaries:** equal ranks
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/SessionHardeningPolicyTest.kt#lower rank wins - lan displaces wifi direct`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/SessionHardeningPolicyTest.kt#tie keeps existing - documented behavior`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/SessionHardeningPolicyTest.kt#unknown never wins against any known path`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### TRUST-R-006 — Only https/wss hub addresses are accepted (loopback and the development opt-in excepted), and credentials in a URL are invalid

- **Priority:** P0
- **Area / module:** trust / `:core:enterprise`
- **Source of the requirement:** `HubUrlPolicy` KDoc; 2026-10-19 review FIX-1
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicy.kt:71`
- **Preconditions:** none
- **Input:** `https://`, `http://` to a public host, `http://127.0.0.1`, `https://user:pass@host`, garbage
- **Expected output / state change:** secure accepted; cleartext refused unless loopback or opted in; user-info invalid
- **Prohibited:** sending the device bearer over cleartext
- **Failure conditions:** a refusal verdict
- **Boundaries:** `https://trusted.example@evil.example`
- **Tests:** `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#secureSchemesAreAccepted`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#cleartextIsRefusedExceptLoopbackOrTheDevelopmentOptIn`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#garbageAndCredentialsInTheAddressAreInvalid`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#onlyThisMachineItselfMayBeReachedInTheClear`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#anAddressWithABrokenHostOrPortIsInvalid`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting any name that starts with 127 failed one; accepting port 0 failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### TRUST-R-007 — Two addresses name the same hub only when host, effective port and path all match

- **Priority:** P0
- **Area / module:** trust / `:core:enterprise`
- **Source of the requirement:** plan M2 (hubs under `/o/<slug>`); `HubUrlPolicy` KDoc
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicy.kt:90`
- **Preconditions:** a pinned hub
- **Input:** another organisation's path on the same master; a different port; ws vs https
- **Expected output / state change:** a different path is a different hub; ws/wss map to http/https
- **Prohibited:** a token for `/o/acme` sent to `/o/other`
- **Failure conditions:** false
- **Boundaries:** trailing `/flash-relay` segment stripped, nothing else
- **Tests:** `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#sameHubComparesHostAndEffectivePort`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#sameHubComparesThePathToo`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#baseUrlKeepsTheHubPathAndStripsOnlyATrailingRelaySegment`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicyTest.kt#anInvalidAddressIsNeverTheSameHubAsAnything`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** CAUGHT (comparing invalid addresses as text failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### TRUST-R-008 — A revoke notice removes the peer's trust on the other side, and both sides persist pairing trust only in their own store

- **Priority:** P0
- **Area / module:** trust / `:core:security`
- **Source of the requirement:** ADR-042; ADR-351
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/FlashPairingCoordinator.kt:331`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/FlashPairingCoordinator.kt:347`
- **Preconditions:** two paired coordinators
- **Input:** a revoke from one side
- **Expected output / state change:** the other side's trusted set no longer contains the peer
- **Prohibited:** a revoked peer still trusted after the notice
- **Failure conditions:** none
- **Boundaries:** a rename during a pairing
- **Tests:** `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/pairing/FlashPairingCoordinatorTest.kt#aRevokeNoticeRemovesThePeerOnTheOtherSide`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/pairing/FlashPairingCoordinatorTest.kt#bothSidesDeriveTheSameCode_andEachPersistsTrustInItsOwnStore`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/pairing/FlashPairingCoordinatorTest.kt#aPairingOverAnUnpinnedInboundConnection_pinsTheKeyTheCodeCovered`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### TRUST-R-009 — Group proof sessions: one in flight per peer and group, a 20 s timeout, and at most 5 failures per peer in 10 minutes

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** GM-5; `GroupProofSessions` KDoc
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessions.kt:96`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessions.kt:41`
- **Preconditions:** a session with a `gs1` peer
- **Input:** two simultaneous initiations; a silent peer; six wrong-secret proofs
- **Expected output / state change:** both callers share one proof; TIMEOUT after 20 s; the sixth attempt is blocked
- **Prohibited:** a proof result persisted; a bare OK without an outstanding proof marking the peer proved
- **Failure conditions:** TIMEOUT, FAILED, UNSUPPORTED
- **Boundaries:** session down clears proved groups
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessionsTest.kt#test_two_simultaneous_initiations_share_one_proof`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessionsTest.kt#test_timeout_after_20_seconds`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessionsTest.kt#test_rate_limiter_blocks_excessive_failures`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessionsTest.kt#test_session_down_clears_proved_groups`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessionsTest.kt#r03_a_bare_ok_result_with_no_outstanding_proof_does_not_mark_the_peer_proved`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessionsTest.kt#test_relay_attack_mitm_tls_mismatch_fails`
- **Category:** state-machine, concurrency, security
- **Status:** COVERED
- **Note:** moved to `commonTest` (2026-12-13), so both JVM/desktop and Android host targets now execute all 13 `GroupProofSessionsTest` cases.
- **Mutation:** CAUGHT (`(current?.failures ?: 0) < maxFailures -> true` in `GroupProofSessions.kt:49` failed 1/13 in `GroupProofSessionsTest` on `:core:messaging:testAndroidHostTest`)
- **Last verified:** 2026-12-13, PASS (`:core:messaging:jvmTest` 477/0/0; `:core:messaging:testAndroidHostTest` 766/0/0)

### TRUST-R-010 — A stranger asking about an unknown group gets the same answer as for a known one (no group-existence oracle)

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** GM-5 (dummy responder privacy)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessions.kt:352`
- **Preconditions:** a peer that does not know the group
- **Input:** a hello for a group id this device does not hold
- **Expected output / state change:** a challenge indistinguishable from a real one; the proof then fails
- **Prohibited:** an immediate "unknown group" answer
- **Failure conditions:** FAILED after the dummy exchange
- **Boundaries:** none
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/GroupProofSessionsTest.kt#test_stranger_unknown_group_dummy_responder_privacy`
- **Category:** security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 2026-12-13, PASS (`:core:messaging:jvmTest` 477/0/0; `:core:messaging:testAndroidHostTest` 766/0/0)

### TRUST-R-011 — A tap on "Accept", the other device's answer and the pairing clock never undo each other

- **Priority:** P1
- **Area / module:** pairing / `:core:security`
- **Source of the requirement:** `SEC-D03-01`; `ERROR-1189`
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/FlashPairingProtocol.kt:445`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/FlashPairingProtocol.kt:201`
- **Preconditions:** both devices show the code
- **Input:** two of these at the same moment, on different threads
- **Expected output / state change:** both count; the confirmation goes out once, after both people accepted
- **Prohibited:** a lost tap that leaves the prompt open; two confirmations for one pairing
- **Failure conditions:** —
- **Boundaries:** two taps at once count as one
- **Tests:** `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/pairing/PairingRaceTest.kt#accepting at the moment the other device's answer arrives keeps both and reports them once`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/pairing/PairingRaceTest.kt#accepting as the clock ticks keeps the tap`, `core/security/src/jvmTest/kotlin/com/transfer/flash/core/security/pairing/PairingRaceTest.kt#two taps at once count as one`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (all three failed within three rounds on the code before `ERROR-1189`)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)
### TRUST-R-012 — A pairing is confirmed in two ways only, both after this person accepted; a late, repeated or foreign message changes nothing

- **Priority:** P0
- **Area / module:** pairing / `:core:security`
- **Source of the requirement:** ADR-042; SEC-D03-01
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/PairingSessionStateMachine.kt:352`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/PairingSessionStateMachine.kt:364`, `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/PairingSessionStateMachine.kt:186`
- **Preconditions:** —
- **Input:** each of 14 steps with each of 26 events, among them the messages of another request, a wrong code and another key
- **Expected output / state change:** the written table; everything else leaves the session as it was
- **Prohibited:** "paired" without a tap on Accept; an ended pairing that comes back
- **Failure conditions:** —
- **Boundaries:** one millisecond before and at each time limit
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingTransitionTableTest.kt#everyStepAnswersEveryEventAsWrittenHere`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingTransitionTableTest.kt#aPairingIsConfirmedOnlyAfterThisPersonAccepted`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingTransitionTableTest.kt#decliningLeavesNothingOfTheOldSessionBehind`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingTransitionTableTest.kt#aPeerThatAcceptsFirstIsRemembered`
- **Category:** state machine, security
- **Status:** COVERED
- **Mutation:** CAUGHT (a right code before the tap failed two; finishing before the other side accepted failed two; keeping the old session after a decline failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## WIRE — Formats between devices and hubs of different versions

### WIRE-R-001 — What a person wrote arrives unchanged, with its lines; a name or an id never brings back a control character

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `ERROR-1179`; `FlashTextFraming` KDoc
- **Enforced at:** `core/common/src/commonMain/kotlin/com/transfer/flash/core/common/protocol/FlashTextFraming.kt:63`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/ChatTextFrameCodec.kt:133`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodec.kt:410`
- **Preconditions:** —
- **Input:** a message and a reply with line breaks and tabs, in a direct chat, a signed group and older messages; a name with a line break
- **Expected output / state change:** the message is the same on the other device and its signature holds; the name shows the escape
- **Prohibited:** `%0A` in a message; a line break in a name or a log line
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/ChatTextGoldenTest.kt#onlyWhatAPersonWroteGetsItsLineBreaksBack`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#messagesReceiptsAndDeletes`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#catchUpFrames`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a signed message with several lines arrives whole on every device`
- **Category:** contract, security
- **Status:** COVERED
- **Mutation:** CAUGHT (leaving the lines escaped failed four; line breaks in names failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-002 — Chat messages, receipts, reactions, deletes and looks keep their exact text

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/ChatTextFrameCodec.kt:84`
- **Preconditions:** —
- **Input:** one sample of every kind, with and without its optional parts
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** a device or hub with another version that cannot read this one
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/ChatTextGoldenTest.kt#everyChatLineIsWrittenExactlyLikeThisAndReadBackTheSame`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/ChatTextGoldenTest.kt#aDeleteForEveryoneIsWrittenExactlyLikeThisAndReadBackTheSame`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/ChatTextGoldenTest.kt#aChatLookIsWrittenExactlyLikeThisAndReadBackTheSame`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (one letter of a receipt failed one; another version number of a look failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-003 — Every group message keeps its exact text

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodec.kt:115`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodec.kt:731`
- **Preconditions:** —
- **Input:** one sample of every kind, with and without its optional parts
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** a device or hub with another version that cannot read this one
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#membershipFramesOfAnOlderGroup`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#aBundleOfCertificatesWithAndWithoutItsOptionalParts`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#messagesReceiptsAndDeletes`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#catchUpFrames`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#aFileOfferedToAGroup`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#framesThatProveMembership`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupTextGoldenTest.kt#framesOfAskingToJoin`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (one letter of a read mark failed one; one letter of a key change failed two; one letter of a history request failed one; one letter of a file offer failed one; one letter of a join answer failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-004 — The message that carries a hub file keeps its exact text

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/HubFileFrameCodec.kt:92`
- **Preconditions:** —
- **Input:** a file for one person and for a group
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** a device or hub with another version that cannot read this one
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/HubFileTextGoldenTest.kt#aHubFileTicketIsWrittenExactlyLikeThisAndReadBackTheSame`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (one letter failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-005 — Every call message keeps its exact text

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallFrameCodec.kt:159`
- **Preconditions:** —
- **Input:** one sample of every kind, with and without its optional parts
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** a call that an installed app cannot answer
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/calling/src/jvmTest/kotlin/com/transfer/flash/core/calling/CallFrameGoldenTest.kt#every call line is written exactly like this and read back the same`, `core/calling/src/jvmTest/kotlin/com/transfer/flash/core/calling/CallFrameGoldenTest.kt#every kind of call frame has a line here`, `core/calling/src/jvmTest/kotlin/com/transfer/flash/core/calling/CallFrameGoldenTest.kt#the words for a band, a reaction and a refusal do not change`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (another word for yes failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-006 — Presence, link and reachability messages keep their exact text

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/presence/PresenceCodec.kt:106`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/mode/LinkCodec.kt:32`
- **Preconditions:** —
- **Input:** one sample of every kind, with and without its optional parts
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** a device or hub with another version that cannot read this one
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/NetworkTextGoldenTest.kt#every presence line is written exactly like this and read back the same`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/NetworkTextGoldenTest.kt#every link line is written exactly like this and read back the same`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/NetworkTextGoldenTest.kt#every probe line is written exactly like this`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (one letter of a presence line failed one; one letter of a link line failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-007 — Push-to-talk messages and packets of speech keep their exact form

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/protocol/PttAudioFrame.kt:94`
- **Preconditions:** —
- **Input:** one sample of every kind, with and without its optional parts
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** a device or hub with another version that cannot read this one
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/protocol/PttTextGoldenTest.kt#every session line is written exactly like this and read back the same`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/protocol/PttTextGoldenTest.kt#a ping is written exactly like this and read back the same`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/protocol/PttAudioGoldenTest.kt#a packet of speech is written exactly like this and read back the same`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (one changed byte failed one; another name for the delay failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-008 — Pairing messages keep their exact text

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/pairing/PairingWireCodec.kt:83`
- **Preconditions:** —
- **Input:** one sample of every kind, with and without its optional parts
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** two versions that cannot pair
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingTextGoldenTest.kt#aGreetingIsWrittenExactlyLikeThis`, `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/pairing/PairingTextGoldenTest.kt#everyPairingLineIsWrittenExactlyLikeThisAndReadBackTheSame`
- **Category:** contract, security
- **Status:** COVERED
- **Mutation:** CAUGHT (one letter failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-009 — What a device tells the network to be found keeps its exact text

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** `docs/protocol.md`; AGENTS.md ("Preserve wire compatibility")
- **Enforced at:** `core/discovery/src/commonMain/kotlin/com/transfer/flash/core/discovery/multicast/MulticastProtocol.kt:81`, `core/discovery/src/commonMain/kotlin/com/transfer/flash/core/discovery/core/TxtCodec.kt:44`
- **Preconditions:** —
- **Input:** a device with and without its optional parts
- **Expected output / state change:** exactly the text in the test, which also reads back the same
- **Prohibited:** new and installed apps that cannot see each other
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/discovery/src/commonTest/kotlin/com/transfer/flash/core/discovery/multicast/DiscoveryTextGoldenTest.kt#theRecordsOfAServiceAreExactlyTheseAndReadBackTheSame`, `core/discovery/src/commonTest/kotlin/com/transfer/flash/core/discovery/multicast/DiscoveryTextGoldenTest.kt#anAnnouncementIsWrittenExactlyLikeThisAndReadBackTheSame`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (a renamed key failed two)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-010 — The JSON of the hub and of both consoles keeps its field names and types, and a new field is optional

- **Priority:** P0
- **Area / module:** formats / several `core` modules
- **Source of the requirement:** ADR-109; `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/hub-protocol/src/commonMain/kotlin/com/transfer/flash/core/hubprotocol/rest/RestDtos.kt:58`
- **Preconditions:** —
- **Input:** every request and answer the hub, the admin console and the master console know
- **Expected output / state change:** the lists in `server/src/test/resources/json-shapes`
- **Prohibited:** a renamed field, another type, or a field that became required
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/contract/JsonShapeContractTest.kt#hub JSON keeps its field names, types and optional fields`, `server/src/test/kotlin/com/transfer/flash/server/contract/JsonShapeContractTest.kt#admin console JSON keeps its field names, types and optional fields`, `server/src/test/kotlin/com/transfer/flash/server/contract/JsonShapeContractTest.kt#master console JSON keeps its field names, types and optional fields`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (renaming one field failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### WIRE-R-011 — The first line of every connection between two devices keeps its exact text

- **Priority:** P0
- **Area / module:** formats / `:core:network`
- **Source of the requirement:** `docs/protocol.md` (session greeting)
- **Enforced at:** `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:415`, `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:631`, `core/network/src/jvmMain/kotlin/com/transfer/flash/core/network/ws/JvmWsFlashNetwork.kt:336`, `core/network/src/jvmMain/kotlin/com/transfer/flash/core/network/ws/JvmWsFlashNetwork.kt:539`
- **Preconditions:** —
- **Input:** a connection made and one received, with and without extra abilities; the other device sends only the oldest fields
- **Expected output / state change:** the same text on Android and desktop; the older device is accepted
- **Prohibited:** a renamed field; a new field in the middle
- **Failure conditions:** —
- **Boundaries:** a name with spaces, `%` and `=`
- **Tests:** `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/AndroidHelloGoldenTest.kt#the line this host sends when it dials`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/AndroidHelloGoldenTest.kt#the line this host answers with`, `core/network/src/jvmTest/kotlin/com/transfer/flash/core/network/ws/JvmHelloGoldenTest.kt#the line this host sends when it dials`, `core/network/src/jvmTest/kotlin/com/transfer/flash/core/network/ws/JvmHelloGoldenTest.kt#the line this host answers with`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** CAUGHT (another name for the abilities failed one test for each direction, on both hosts)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## LINK — Connections between devices

### LINK-R-001 — A dial that names a device connects only to that device

- **Priority:** P0
- **Area / module:** network / `:core:network`
- **Source of the requirement:** ADR-040; review R-02
- **Enforced at:** `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:452`, `core/network/src/jvmMain/kotlin/com/transfer/flash/core/network/ws/JvmWsFlashNetwork.kt:370`
- **Preconditions:** —
- **Input:** another device answers the dialled address
- **Expected output / state change:** the dial fails and no session is registered
- **Prohibited:** messages for one contact going to another
- **Failure conditions:** —
- **Boundaries:** with and without TLS
- **Tests:** `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/DialedIdBindingTest.kt#a named dial answered with a different HELLO id is refused and registers no session`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/DialedIdBindingTest.kt#a named dial answered with the same HELLO id still succeeds`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/DialedIdBindingTest.kt#without TLS a named dial with a different HELLO id is refused as well`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (without the comparison the test failed)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-002 — An incoming connection is refused when its key is not the one pinned for the id it claims

- **Priority:** P0
- **Area / module:** network / `:core:network`
- **Source of the requirement:** ADR-040; SEC-D02-02
- **Enforced at:** `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:584`, `core/network/src/jvmMain/kotlin/com/transfer/flash/core/network/ws/JvmWsFlashNetwork.kt:492`
- **Preconditions:** —
- **Input:** a device that claims a contact's id
- **Expected output / state change:** the connection closes; a stranger's first contact is accepted but not pinned
- **Prohibited:** taking over a contact's session, or pinning a stranger
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/InboundIdentityBindingTest.kt#attacker claiming a paired contact's id is refused`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/InboundIdentityBindingTest.kt#the real contact with the pinned key is admitted`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/InboundIdentityBindingTest.kt#first inbound contact from an unknown device is admitted but never pinned (SEC-D02-02)`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting any key failed the test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-003 — Without working encryption nothing connects; there is no plain-text fallback

- **Priority:** P0
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `docs/security.md`
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/tls/TransportSecurity.kt:43`
- **Preconditions:** —
- **Input:** the encryption setup fails twice
- **Expected output / state change:** an error
- **Prohibited:** a connection without encryption
- **Failure conditions:** —
- **Boundaries:** one retry
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/tls/TransportSecurityTest.kt#retriesOnceThenSucceeds`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/tls/TransportSecurityTest.kt#failsClosedInsteadOfReturningAPlaintextFallback`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (no retry failed one; another error failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-004 — Stopping closes every connection, also one that is just being made

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `FlashNetwork.stop` KDoc; `ERROR-1178`
- **Enforced at:** `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:687`, `core/network/src/jvmMain/kotlin/com/transfer/flash/core/network/ws/JvmWsFlashNetwork.kt:566`
- **Preconditions:** —
- **Input:** another device connects at the moment this one stops
- **Expected output / state change:** the other device sees the connection end
- **Prohibited:** showing a stopped device as online
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/StopDuringConnectTest.kt#aDeviceThatConnectsWhileThisOneStopsIsDisconnected`, `core/network/src/jvmTest/kotlin/com/transfer/flash/core/network/ws/JvmStopDuringConnectTest.kt#aDeviceThatConnectsWhileThisOneStopsIsDisconnected`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (both tests failed on the code before `ERROR-1178`)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-005 — A lost connection is dialled again by one loop per device, which follows a new address and ends with a wanted disconnect

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** ERROR-026; ERROR-1176
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/resilience/RedialJobs.kt:26`, `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:323`, `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:979`
- **Preconditions:** —
- **Input:** a connection drops
- **Expected output / state change:** it returns by itself, also when the device comes back at another address
- **Prohibited:** a loop that ended still counting as running, or dialling a device the person disconnected
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/RedialJobsTest.kt#a loop that ends at once is not left marked as running`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/RedialJobsTest.kt#a new loop cancels the old one and stays listed when the old one ends`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/WsFlashNetworkTest.kt#testRedialLoopFollowsADiscoveredRouteAfterTheOldOneWentStale`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/WsFlashNetworkTest.kt#testAcceptingSideBackupRedialRecoversInboundOnlySession`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/WsFlashNetworkTest.kt#testLocalDisconnectSuppressesBackupRedialOfInboundPeer`, `core/network/src/jvmTest/kotlin/com/transfer/flash/core/network/ws/JvmLocalDisconnectTest.kt#aDeviceDisconnectedHereIsNotDialledAgain`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (a loop that is not taken off the list failed the test; forgetting a wanted disconnect failed one on Android; and one on desktop; not following a new address failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-006 — A silent connection is closed; a device that was asleep gets one more chance first

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `WsKeepalive` KDoc
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/ws/WsKeepalive.kt:202`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/ws/WsKeepalive.kt:189`
- **Preconditions:** —
- **Input:** no traffic for longer than the timeout
- **Expected output / state change:** the connection closes; after a stall it is asked once more, then closes
- **Prohibited:** closing a healthy connection after a screen-off freeze, or keeping a dead one for ever
- **Failure conditions:** —
- **Boundaries:** silence exactly at the timeout is not fatal
- **Tests:** `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/WsKeepaliveTest.kt#silence across on-time ticks closes the connection`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/WsKeepaliveTest.kt#silence exactly at the liveness timeout is not yet fatal`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/WsKeepaliveTest.kt#three minute screen-off freeze does not close a healthy session`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/WsKeepaliveTest.kt#chronically late ticks cannot keep a dead session alive forever`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (closing at the timeout itself failed the test; forgiving every stall failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-007 — After a mass drop, reconnects are spread over 2 seconds

- **Priority:** P2
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `ReconnectStagger` KDoc (PC2)
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/resilience/ReconnectStagger.kt:37`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/resilience/ReconnectStagger.kt:59`
- **Preconditions:** —
- **Input:** four or more drops within 3 s
- **Expected output / state change:** each pair waits its own fixed part of 2 s
- **Prohibited:** delaying a single drop
- **Failure conditions:** —
- **Boundaries:** 3 drops are not a storm, 4 are
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/ReconnectStaggerTest.kt#a single drop is never delayed`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/ReconnectStaggerTest.kt#three drops are not a storm, four within the window are`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/resilience/ReconnectStaggerTest.kt#offsets are stable, inside the spread, and differ across pairs`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (a limit of 5 failed the test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-008 — A device is dialled once at a time, and a failed dial waits before the next

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `ConnectionPlanner` KDoc
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/planner/ConnectionPlanner.kt:254`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/planner/ConnectionPlanner.kt:257`
- **Preconditions:** —
- **Input:** a device seen again while a dial runs or just after one failed
- **Expected output / state change:** no second dial until the wait is over; a live session clears the wait
- **Prohibited:** several dials to one device at once
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/planner/ConnectionPlannerTest.kt#no second attempt while the first is in flight, even after the window`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/planner/ConnectionPlannerTest.kt#finished attempt is suppressed until the window passes`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/planner/ConnectionPlannerTest.kt#a live session clears suppression so a later drop re-arms at once`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (ignoring the running dial failed one; no wait failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-009 — A hidden device is never reported and reports nobody, and a contact is reported only to someone who also has it

- **Priority:** P0
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `PresenceState` KDoc
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/presence/PresenceState.kt:276`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/presence/PresenceState.kt:396`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/presence/PresenceState.kt:398`
- **Preconditions:** —
- **Input:** presence reports between devices
- **Expected output / state change:** only mutual contacts that agreed are reported
- **Prohibited:** telling a stranger who is nearby
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/presence/PresenceStateTest.kt#aNonMutualContactIsNeverLeaked`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/presence/PresenceStateTest.kt#aContactTheReceiverDidNotAskForIsNotReportedWhenItAsksForOthers`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/presence/PresenceStateTest.kt#aReporterThatGoesGhostWithdrawsItsReportsAndSendsNoMore`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/presence/PresenceStateTest.kt#aGhostDeviceIsNeverLeaked`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/presence/PresenceStateTest.kt#switchingToGhostWithdrawsTheDeviceFromEveryReport`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/presence/PresenceStateTest.kt#aDeviceThatNeverSaidShareIsNotReported`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (reporting while hidden failed one; assuming consent failed one; reporting everyone failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-010 — The app searches only private home-size networks by itself, after 60 quiet seconds and at most every 10 minutes

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `SweepPolicy` and `SubnetSweepPlan` KDoc
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/sweep/SubnetSweepPlan.kt:54`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/sweep/SweepPolicy.kt:62`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/sweep/SweepPolicy.kt:68`
- **Preconditions:** —
- **Input:** a network where nothing is found
- **Expected output / state change:** one search of at most 253 addresses
- **Prohibited:** probing a public network, or searching while someone is connected
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/sweep/SubnetSweepPlanTest.kt#only RFC 1918 space is swept`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/sweep/SubnetSweepPlanTest.kt#a subnet wider than 24 is refused when automatic`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/sweep/SweepPolicyTest.kt#auto is due only after 60 seconds of nothing reachable`, `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/sweep/SweepPolicyTest.kt#auto covers a network once per 10 minutes`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (any address failed one; 1 ms early failed one; 1 ms early failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### LINK-R-011 — A connection that has already closed is never listed and never replaces a working one

- **Priority:** P1
- **Area / module:** network / `:core:network`
- **Source of the requirement:** `ERROR-1188`
- **Enforced at:** `core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt:690`, `core/network/src/jvmMain/kotlin/com/transfer/flash/core/network/ws/JvmWsFlashNetwork.kt:569`
- **Preconditions:** —
- **Input:** another device closes the connection right after its greeting
- **Expected output / state change:** the connection is refused; one that was working stays
- **Prohibited:** showing a device as online with nobody there; closing the working connection
- **Failure conditions:** —
- **Boundaries:** a close while the entry is being made takes it off again
- **Tests:** `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/StopDuringConnectTest.kt#aDeviceThatHangsUpBeforeItIsListedIsNotShownAsOnline`, `core/network/src/androidHostTest/kotlin/com/transfer/flash/core/network/ws/StopDuringConnectTest.kt#aConnectionThatIsAlreadyClosedDoesNotReplaceAWorkingOne`, `core/network/src/jvmTest/kotlin/com/transfer/flash/core/network/ws/JvmStopDuringConnectTest.kt#aDeviceThatHangsUpBeforeItIsListedIsNotShownAsOnline`, `core/network/src/jvmTest/kotlin/com/transfer/flash/core/network/ws/JvmStopDuringConnectTest.kt#aConnectionThatIsAlreadyClosedDoesNotReplaceAWorkingOne`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (all four failed on the code before `ERROR-1188`)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)
### LINK-R-012 — A connection or presence frame that arrives as the regular check begins is still handled

- **Priority:** P2
- **Area / module:** connections / `:core:network`
- **Source of the requirement:** PC5; ERROR-1193
- **Enforced at:** `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/resilience/ReceiveWithin.kt:17`, `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/mode/ConnectionModeController.kt:102`
- **Preconditions:** —
- **Input:** a request to close an idle connection in the instant the 60-second wait ends
- **Expected output / state change:** the answer, as at any other time
- **Prohibited:** a request that gets no answer until the other side asks again
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/network/src/commonTest/kotlin/com/transfer/flash/core/network/mode/ConnectionModeControllerTest.kt#a park request that arrives as the regular check begins is still answered`
- **Category:** concurrency, boundary
- **Status:** COVERED
- **Mutation:** CAUGHT (waiting with a cancelled receive lost the request)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## XFER — 1:1 file transfer, resume, storage

### XFER-R-001 — A chunk whose SHA-256 does not match is never written, never marked done, and is not acknowledged

- **Priority:** P0
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-014, ADR-015; `ReceivePipeline` KDoc
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipeline.kt:519`
- **Preconditions:** an accepted incoming transfer
- **Input:** a chunk frame whose payload hash differs from its header
- **Expected output / state change:** `Rejected(HASH_MISMATCH)`; the sink is not written; the done-set is unchanged
- **Side effects:** no ack, so the sender repairs the chunk
- **Prohibited:** writing any byte of the bad chunk; counting progress
- **Failure conditions:** repeated mismatches end in the whole-file check failing (XFER-R-004)
- **Boundaries:** last short chunk
- **Tests:** `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipelineTest.kt#corrupted chunk is rejected without write and NACKed via ack absence`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-002 — A duplicate chunk is acknowledged again but never rewritten or counted twice

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-018 (multi-stream), ADR-019
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipeline.kt:470`
- **Preconditions:** chunk i already written
- **Input:** chunk i again
- **Expected output / state change:** an immediate ack; progress and done-set unchanged; no second write
- **Prohibited:** double-counted bytes; progress above 100 %
- **Failure conditions:** none
- **Boundaries:** retransmission after a lost ack
- **Tests:** `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipelineTest.kt#duplicate chunk idempotent - still acked immediately but never rewritten`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipelineTest.kt#retransmitted duplicate chunk emits immediate ack without double counting progress or done-set`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-003 — Chunks out of range, of the wrong size, for an unknown transfer or file, or in the wrong direction are rejected without a write

- **Priority:** P0
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** docs/protocol.md "Chunk framing v2"; AGENTS.md §19 (validate received metadata)
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipeline.kt:464`, `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipeline.kt:466`, `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipeline.kt:132`
- **Preconditions:** a receive pipeline
- **Input:** index ≥ count, a wrong length, a foreign transfer id or file id, a malformed frame, a FILE_START with broken chunk math
- **Expected output / state change:** `Rejected` with the matching reason; nothing written
- **Prohibited:** a write outside the file's range
- **Failure conditions:** the reject reasons `UNKNOWN_TRANSFER`, `FILE_ID_MISMATCH`, `MALFORMED_FRAME`
- **Boundaries:** index = count − 1 with a short length
- **Tests:** `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipelineTest.kt#out-of-range and size-mismatched chunks are rejected without write`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipelineTest.kt#chunk for unknown transfer is rejected gracefully`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipelineTest.kt#wrong-direction and malformed frames are rejected`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipelineTest.kt#fileStart validation rejects broken chunk math and sizes`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-004 — A received file whose whole-file digest does not match fails the transfer, is deleted, and its confirmed chunks are forgotten

- **Priority:** P0
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** FA-1, ADR-068
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/chunked/ReceivePipeline.kt:35`
- **Preconditions:** the sender offered `fileSha256Hex`
- **Input:** an assembled file with one flipped byte, or truncated, or extended
- **Expected output / state change:** the row is Failed; the partial file is removed; the chunk rows are cleared; with no digest offered the old behaviour (Completed, flagged unverified) is kept
- **Prohibited:** a damaged file shown as Completed; a mismatch for "nothing to compare"
- **Failure conditions:** a read failure with a promised digest also fails and removes the file
- **Boundaries:** hex case of the digest is ignored
- **Tests:** `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/IncomingIntegrityTest.kt#a damaged file fails the transfer, is deleted, and its confirmed chunks are forgotten`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/IncomingIntegrityTest.kt#one flipped byte is a mismatch`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/IncomingIntegrityTest.kt#a truncated or extended file is a mismatch`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/IncomingIntegrityTest.kt#nothing to compare against, or nothing to read, is unverifiable and never a mismatch`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/IncomingIntegrityTest.kt#read failure with a promised digest fails and removes the partial file`, `desktop/src/jvmTest/kotlin/com/transfer/flash/desktop/DesktopWholeFileIntegrityTest.kt#desktop receive fails deletes damaged file forgets chunks and sends verified false on whole-file mismatch`, `desktop/src/jvmTest/kotlin/com/transfer/flash/desktop/DesktopWholeFileIntegrityTest.kt#desktop receive completes verified and keeps file when whole-file digest matches`
- **Category:** integration, security
- **Status:** COVERED
- **Note:** `DesktopWholeFileIntegrityTest` (added 2026-12-13) covers the desktop receive path end-to-end (`ReceivePipeline` + `OkioRandomAccessSinkHandle` + `FlashInboundRouter` + `RealFlashTransferRepository`) on JVM alongside Android host `IncomingIntegrityTest`.
- **Mutation:** CAUGHT (`wholeFile == WholeFileCheck.MISMATCH -> false` in `FlashInboundRouter.kt:741` failed 1/2 in `DesktopWholeFileIntegrityTest`)
- **Last verified:** 2026-12-13, PASS (`:desktop:jvmTest` 392 tests, 5 Linux skips, `DesktopWholeFileIntegrityTest` 2/2 passed, unrelated flake `ERROR-1160` passed alone; `:core:transfer:testAndroidHostTest` 304/0/0)

### XFER-R-005 — A resumed send whose source changed (size, first-64-KiB SHA-256, or mtime without a prefix) is refused

- **Priority:** P0
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-352
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/SourceIdentity.kt:49`
- **Preconditions:** a stored source identity
- **Input:** a current identity with a changed size, prefix, or mtime
- **Expected output / state change:** `Changed` for a size or prefix change even with the same mtime; a touch with the same prefix is conservatively refused; a stored size-only row is unverifiable
- **Side effects:** the sender clears its chunks and sends cancel (ADR-352)
- **Prohibited:** resuming into a different file
- **Failure conditions:** unverifiable when nothing is stored
- **Boundaries:** no prefix stored
- **Tests:** `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/SourceIdentityTest.kt#a prefix mismatch is a change even when size and mtime match`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/SourceIdentityTest.kt#a touch with the same prefix is conservatively refused`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/SourceIdentityTest.kt#a size change is always a change`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/SourceIdentityTest.kt#no stored identity is unverifiable`
- **Category:** unit
- **Status:** COVERED
- **Note:** moved to `commonTest` (2026-12-13), so both JVM/desktop and Android host targets run all 7 `SourceIdentityTest` cases.
- **Mutation:** CAUGHT (`!storedPrefix.equals(...) -> false` in `SourceIdentity.kt:61` failed 1/7 in `SourceIdentityTest` on `:core:transfer:jvmTest`)
- **Last verified:** 2026-12-13, PASS (`:core:transfer:jvmTest` 186/0/0; Android host `SourceIdentityTest` passed in `:core:transfer:testAndroidHostTest`, unrelated flake `ERROR-1159`)

### XFER-R-006 — A received name cannot escape the destination: `..`, leading slashes, drive letters and backslashes are neutralised

- **Priority:** P0
- **Area / module:** storage / `:core:engine`
- **Source of the requirement:** AGENTS.md §19 (path traversal)
- **Enforced at:** `core/engine/src/commonMain/kotlin/com/transfer/flash/core/engine/FlashPathSanitizer.kt:49`, `core/engine/src/commonMain/kotlin/com/transfer/flash/core/engine/FlashPathSanitizer.kt:98`
- **Preconditions:** none
- **Input:** `../../etc/passwd`, `/abs`, `C:\x`, `..\\..`, `.`, empty
- **Expected output / state change:** a relative name inside the destination; empty or dot-only names become `unnamed`
- **Prohibited:** any output containing a `..` segment or starting with a separator
- **Failure conditions:** none (always a safe name)
- **Boundaries:** nested relative paths keep their sub-directories
- **Tests:** `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#pathTraversal_dotDotSegmentsStripped`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#pathTraversal_complexEscapeAttemptsStripped`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#leadingSlashes_trimmed`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#driveLetter_colonReplaced`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#emptyOrDotOnly_fallsBackToUnnamed`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#error1144_leadingWhitespaceAfterSlashOrDotDotIsTrimmedIdempotently`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerPropertyTest.kt#no sanitized path ever contains a parent segment or an absolute root`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerPropertyTest.kt#sanitizing is idempotent`
- **Category:** unit, security, property, regression(ERROR-1158)
- **Status:** COVERED
- **Mutation:** CAUGHT (dropping `:` from `ILLEGAL_CHARS_REGEX` failed 2/3 in `FlashPathSanitizerPropertyTest`; property test also uncovered real bug `ERROR-1158`, fixed red → green)
- **Last verified:** 2026-12-13, PASS (`:core:engine:jvmTest` 201/0/0, 1 Windows-only skip; `:core:engine:testAndroidHostTest` 141/0/0)

### XFER-R-007 — Windows reserved device names, illegal characters, trailing dots and over-long names are made safe, keeping the extension

- **Priority:** P1
- **Area / module:** storage / `:core:engine`
- **Source of the requirement:** AGENTS.md §19
- **Enforced at:** `core/engine/src/commonMain/kotlin/com/transfer/flash/core/engine/FlashPathSanitizer.kt:19`
- **Preconditions:** none
- **Input:** `CON.txt`, `a<b>.txt`, `name. . `, a 400-character name
- **Expected output / state change:** reserved names prefixed; illegal characters replaced with `_`; trailing dots and spaces trimmed; length truncated with the extension kept; Unicode and spaces preserved
- **Prohibited:** creating a file Windows cannot open or delete
- **Failure conditions:** none
- **Boundaries:** reserved name with an extension and trailing spaces
- **Tests:** `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#windowsReservedNames_prefixed`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#illegalCharacters_replacedWithUnderscores`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#longFileName_truncatesPreservingExtension`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#trailingDotsAndSpaces_trimmed`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/FlashPathSanitizerTest.kt#unicodeCharacters_preserved`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-008 — An incoming offer that does not fit the free space is refused by name, declined locally and cancelled to the sender

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** FA-2, ADR-068
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepository.kt:2141`
- **Preconditions:** a known free-space figure
- **Input:** an offer larger than free space; one exactly fitting; unknown free space; a resume needing only the remainder
- **Expected output / state change:** Failed with "not enough space" naming both amounts; an exact fit or unknown space is admitted; a resume needs only what is left
- **Side effects:** a cancel frame to the sender
- **Prohibited:** starting a receive that will fill the disk
- **Failure conditions:** the sentence from `TransferFailureText.notEnoughSpace`
- **Boundaries:** needed == free
- **Tests:** `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/TransferRefusalAndWordingTest.kt#an offer that does not fit is refused by name, declined locally and cancelled to the sender`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/TransferRefusalAndWordingTest.kt#an offer that exactly fits, or has no known free space, is admitted untouched`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/TransferRefusalAndWordingTest.kt#a resumed transfer only needs room for what is left`
- **Category:** integration, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-009 — Sending an empty file gives a visible Failed row with the empty-file sentence, never a send

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** FA-6
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepository.kt:678`
- **Preconditions:** none
- **Input:** a 0-byte source; a negative size; Retry on such a row
- **Expected output / state change:** Failed with `TransferFailureText.EMPTY_FILE` (or `UNREADABLE_FILE` for a negative size); Retry fails visibly again instead of throwing on the worker
- **Prohibited:** an invisible failure; a crash on Retry
- **Failure conditions:** as above
- **Boundaries:** unknown size measured from the source first
- **Tests:** `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/TransferRefusalAndWordingTest.kt#an empty file or a negative size gives a visible Failed row, not a send`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/TransferRefusalAndWordingTest.kt#retrying a zero-byte failed row fails visibly instead of throwing on the worker`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-010 — A cancelled or declined transfer is never relaunched by resume, and nothing is sent to the peer

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-219 (audit B-01)
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/model/FlashTransfer.kt:98`
- **Preconditions:** a Cancelled row
- **Input:** `resumeTransfer`
- **Expected output / state change:** the row stays Cancelled; no frame is emitted
- **Prohibited:** re-sending a file the user cancelled
- **Failure conditions:** a refusal result
- **Boundaries:** a declined (receiver-cancelled) row
- **Tests:** `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepositoryTest.kt#B-01 resume refuses a cancelled or declined row and emits nothing to the peer`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepositoryTest.kt#B-01 a cancelled send is not relaunched by resume`
- **Category:** integration, regression(B-01)
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-011 — A late remote control frame never rewrites a finished row (PAUSE after Completed/Cancelled/Failed; CANCEL or RESUME after Completed/Cancelled)

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-219 (audit B-03)
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepository.kt:1534`
- **Preconditions:** a finished row
- **Input:** PAUSE, CANCEL or RESUME from the peer
- **Expected output / state change:** the row keeps its state; a log line says the control was ignored
- **Prohibited:** a Completed row turning Paused or Cancelled
- **Failure conditions:** none
- **Boundaries:** RESUME on a Failed send is allowed (the receiver's Retry)
- **Tests:** `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepositoryTest.kt#B-03 a late remote control frame does not rewrite a finished row`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepositoryTest.kt#a finished receive is not taken back to Downloading by a late sink open or progress tick`
- **Category:** state-machine, regression(B-03)
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-012 — `FlashTransfer.canRetry` is the one Retry predicate: never for Cancelled or Completed, and for a hub transfer only when Failed

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-219 (B-06), ADR-220 (C-07); owner answer A-1 (2026-12-30)
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/model/FlashTransfer.kt:98`
- **Preconditions:** none
- **Input:** every state × viaHub
- **Expected output / state change:** false for Cancelled and Completed; for viaHub true only for Failed; for a direct transfer true for Queued, Active, Paused and Failed
- **Prohibited:** Retry on a cancelled or finished row; Retry on a hub row that continues by itself
- **Failure conditions:** none
- **Boundaries:** a direct row that is still running reports true; every caller asks only about Failed rows
- **Tests:** `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/model/FlashTransferCanRetryTest.kt#a cancelled transfer never offers Retry`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/model/FlashTransferCanRetryTest.kt#a hub transfer offers Retry only when Failed`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/model/FlashTransferCanRetryTest.kt#a direct failed transfer offers Retry`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/model/FlashTransferCanRetryTest.kt#a completed transfer never offers Retry`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/model/FlashTransferCanRetryTest.kt#a direct transfer that has not ended can still be retried`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (dropping `state != FlashTransferState.Completed &&` failed 2/5; dropping `state != FlashTransferState.Cancelled &&` failed 2/4 in `FlashTransferCanRetryTest`)
- **Last verified:** 2026-12-30, PASS (`:core:transfer:jvmTest` 193/0/0; `:core:transfer:testAndroidHostTest` 318/0/0)

### XFER-R-013 — Failure reasons reach people as sentences; raw exception text and control tokens never do

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** FA-3; ADR-219 (`displayReason`)
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/TransferFailureText.kt:163`
- **Preconditions:** none
- **Input:** known reasons, unknown or missing reasons, control reasons, swarm reasons
- **Expected output / state change:** a known sentence; unknown becomes the generic sentence; sizes in decimal units
- **Prohibited:** an exception message or `reason=...` token on a row
- **Failure conditions:** none
- **Boundaries:** null reason
- **Tests:** `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/TransferRefusalAndWordingTest.kt#known reasons become a sentence and the raw text never reaches the user`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/TransferRefusalAndWordingTest.kt#an unknown or missing reason becomes the generic sentence, not the exception text`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/TransferFailureTextTest.kt#displayReasonTurnsControlReasonsIntoSentencesAndPassesOthersThrough`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-014 — The resume bit vector marks each chunk once, rejects foreign indexes, and its serialized form is stable

- **Priority:** P0
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-019 (resume from the persisted done-set)
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/chunked/ResumeBitVector.kt:61`
- **Preconditions:** a vector for N chunks
- **Input:** marks, serialization, foreign indexes, payloads with padding bits set
- **Expected output / state change:** `markReceived` true only for new marks; padding bits beyond N are cleared on load; invalid payloads rejected; byte-level vectors match
- **Prohibited:** a resumed transfer skipping a chunk it never received
- **Failure conditions:** `fromSerialized` returns null for structurally invalid input
- **Boundaries:** word-aligned totals; the top bit of a word
- **Tests:** `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ResumeBitVectorTest.kt#markReceived returns true only for new marks and rejects out of range`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ResumeBitVectorTest.kt#fromSerialized clears padding bits beyond totalChunks`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ResumeBitVectorTest.kt#fromSerialized rejects structurally invalid payloads`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ResumeBitVectorTest.kt#serialized bytes match the byte level vectors`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ResumeBitVectorTest.kt#merging another vector unions it and ignores chunks past the end of this one`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/chunked/ResumeBitVectorTest.kt#visiting the missing chunks gives the same ones as the list`
- **Category:** unit, contract
- **Status:** COVERED
- **Mutation:** CAUGHT (keeping chunks past the end failed one; skipping the first and last chunk failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### XFER-R-015 — A multi-stream send resolves exactly once; a late receiver-complete is absorbed; all channels dead with gaps is Failed

- **Priority:** P1
- **Area / module:** transfer / `:core:transfer`
- **Source of the requirement:** ADR-018
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/multistream/TransferCompletionStateMachine.kt:41`
- **Preconditions:** a completion state machine
- **Input:** coverage, receiver-complete, grace expiry, all-channels-dead in different orders
- **Expected output / state change:** one emission; resolution is absorbing; full coverage wins over a later channel death
- **Prohibited:** a second completion; Failed after full coverage
- **Failure conditions:** Failed when all channels die with incomplete coverage
- **Boundaries:** zero grace
- **Tests:** `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/multistream/TransferCompletionStateMachineTest.kt#lateReceiverComplete_afterResolution_isAbsorbedWithNoSecondEmission`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/multistream/TransferCompletionStateMachineTest.kt#resolution_isAbsorbing_everyFurtherEventReturnsNone`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/multistream/TransferCompletionStateMachineTest.kt#allChannelsDead_withIncompleteCoverage_resolvesFailed`, `core/transfer/src/commonTest/kotlin/com/transfer/flash/core/transfer/multistream/TransferCompletionStateMachineTest.kt#allChannelsDead_afterFullCoverage_isNoOp_becauseCoverageWinsTheRace`
- **Category:** state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### XFER-R-016 — Android's dataSync timeout pauses every transferring or verifying 1:1 row and never cancels one

- **Priority:** P0
- **Area / module:** transfer / `:app`, `:core:transfer`
- **Source of the requirement:** ADR-219 (audit B-02)
- **Enforced at:** `app/src/main/java/com/transfer/flash/debug/TimeoutStopPlan.kt:22`, `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepository.kt:1071`
- **Preconditions:** the foreground service timeout fires
- **Input:** rows in Transferring and Verifying
- **Expected output / state change:** each becomes Paused with the "Paused by Android" sentence; chunks kept
- **Prohibited:** cancelling a 1:1 transfer; `forgetChunks`
- **Failure conditions:** none
- **Boundaries:** an empty list gives an empty plan
- **Tests:** `app/src/test/java/com/transfer/flash/debug/TimeoutStopPlanTest.kt#everyTransferringRowIsPausedNeverCancelled`, `app/src/test/java/com/transfer/flash/debug/TimeoutStopPlanTest.kt#verifyingRowIsAlsoPausedOnTimeout`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepositoryTest.kt#B-02 pauseForSystem keeps a 1to1 row and says Android paused it`
- **Category:** unit, integration, regression(B-02)
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)
### XFER-R-017 — A paused file continues after the connection was lost and made again, whichever side resumes it

- **Priority:** P0
- **Area / module:** transfers / `:core:transfer`, hosts
- **Source of the requirement:** ADR-018; ERROR-1192
- **Enforced at:** `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/multistream/MultiStreamDispatcher.kt:206`, `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepository.kt:1191`, `core/transfer/src/commonMain/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepository.kt:1683`
- **Preconditions:** —
- **Input:** pause, a lost connection or a restart of the other side, a new connection, then resume
- **Expected output / state change:** a new attempt on the new connection; the finished file has the same SHA-256; pausing again works
- **Prohibited:** "The other device stopped responding" after a tap on Resume; two attempts at once
- **Failure conditions:** —
- **Boundaries:** the connection never broke: the same attempt goes on
- **Tests:** `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepositoryTest.kt#a paused send whose connection was replaced continues on the new one`, `core/transfer/src/androidHostTest/kotlin/com/transfer/flash/core/transfer/RealFlashTransferRepositoryTest.kt#a receiver that resumes after a new connection gets the file, and the new attempt can be paused again`, `desktop/src/jvmTest/kotlin/com/transfer/flash/desktop/TwoDesktopsJourneyTest.kt#two people pair, talk, and a file cut off by a restart is finished`
- **Category:** unit, end to end
- **Status:** COVERED
- **Mutation:** CAUGHT (waking the old attempt failed one; the same when the receiver resumes failed one; letting the old attempt take the new one off the list failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## HUB — Hub server and hub client

### HUB-R-001 — The relay tells a sender "delivered" only after the recipient acknowledges, replays a queued message until acknowledged, and keeps order

- **Priority:** P0
- **Area / module:** hub / `:server:messaging`
- **Source of the requirement:** docs/protocol.md "Hub relay wire v2"; ADR-107
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:200`, `server/messaging/src/main/kotlin/com/transfer/flash/server/mailbox/MailboxQueue.kt:398`
- **Preconditions:** two enrolled devices, one offline
- **Input:** a send to the offline device; its reconnect; its ack
- **Expected output / state change:** the message is replayed on reconnect until acked, then deleted; the sender gets DELIVERED only then; a message arriving after the drain is still delivered in order
- **Prohibited:** DELIVERED before the recipient's ack; loss or reordering across a reconnect
- **Failure conditions:** none
- **Boundaries:** a reconnect racing the old connection's cleanup
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#theSenderLearnsDeliveredOnlyWhenTheRecipientAcknowledges`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aQueuedMessageIsReplayedUntilAcknowledgedThenDeletedAndTheSenderIsTold`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aMessageThatArrivesAfterTheDeviceWasDrainedIsStillDeliveredInOrder`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aReconnectedDeviceIsNotKnockedOutByItsOldConnectionsCleanup`
- **Category:** integration, contract
- **Status:** COVERED
- **Note:** ERROR-959 records this class as flaky under gate load.
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-002 — An acknowledgement removes only the acknowledging device's own rows from the named origin; a forged ack never reaches the peer

- **Priority:** P0
- **Area / module:** hub / `:server:messaging`
- **Source of the requirement:** REV-07 (mailbox ack by sender), ADR-127
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/mailbox/MailboxQueue.kt:467`, `server/messaging/src/main/kotlin/com/transfer/flash/server/mailbox/MailboxQueue.kt:473`
- **Preconditions:** queued rows for device B from A
- **Input:** an ack from C for B's message; an ack from B naming the wrong origin
- **Expected output / state change:** refused; B's rows stay
- **Prohibited:** one device deleting another's mail
- **Failure conditions:** REJECTED
- **Boundaries:** a batch ack (at most 100 ids, RelayFrameCodec)
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aForgedAckIsRefusedAndNeverReachesThePeer`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-003 — A revoked device (by id or by certificate serial) is refused at the handshake and kicked at once when connected

- **Priority:** P0
- **Area / module:** hub / `:server:messaging`, `:server:identity`
- **Source of the requirement:** ADR-129 (revocation list v3); docs/security.md
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:161`
- **Preconditions:** an enrolled device
- **Input:** revoke while connected; connect after revoke with a still-valid certificate
- **Expected output / state change:** immediate kick; handshake refused
- **Prohibited:** a revoked device sending or receiving one more frame
- **Failure conditions:** connection closed
- **Boundaries:** revoked by serial only
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#revokingAConnectedDeviceKicksItImmediately`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aDeviceRevokedByIdIsRefusedAtTheHandshakeEvenWithAValidCertificate`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aDeviceRevokedBySerialIsRefusedAtTheHandshake`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-004 — Revoking a device revokes its id and every certificate serial, survives a restart, and is monotonic and signed

- **Priority:** P0
- **Area / module:** hub / `:server`, `:server:identity`
- **Source of the requirement:** ADR-129, REV-04
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/StepUpAuth.kt:252`
- **Preconditions:** an enrolled device
- **Input:** revoke, revoke twice, restart, re-enrol attempt, root revocation of the delegation
- **Expected output / state change:** revoked after restart; a second revoke does not bump the version; re-enrolment refused until lifted; a root delegation revocation kills every certificate under it
- **Prohibited:** a revocation lost on restart; an unsigned or older list installed
- **Failure conditions:** without a signing right revocation is still enforced but flagged
- **Boundaries:** unenrol frees the id but revokes the certificates
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#revokingADeviceRevokesItsIdAndEveryCertificateSerialAndSurvivesARestart`, `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#revokingTwiceChangesNothingAndDoesNotBumpTheVersion`, `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#aRevokedDeviceIdCanNotEnrolAgainUntilAnAdministratorLiftsTheRevocation`, `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#anOfflineRootSignedListIsAcceptedOnlyWhenSignedByTheRootAndNewer`, `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#aRootRevocationOfTheDelegationKillsEveryCertificateUnderItAndStopsTheHubIssuing`
- **Category:** integration, security, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-005 — Relay abuse limits: a frame flood answers ERR_RATE_LIMIT, an oversized frame closes the socket, and connections per client address are capped

- **Priority:** P1
- **Area / module:** hub / `:server:messaging`
- **Source of the requirement:** docs/protocol.md; REV-01
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:287`
- **Preconditions:** a connected device
- **Input:** a burst of frames; a frame above the size limit; extra connections from one address
- **Expected output / state change:** REJECTED with ERR_RATE_LIMIT; close on oversize; the excess connection refused
- **Prohibited:** unbounded per-connection work
- **Failure conditions:** as above
- **Boundaries:** the cap counted per client address behind a trusted proxy (HUB-R-006)
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aFloodOfFramesIsAnsweredWithErrRateLimit`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#anOversizedWebSocketFrameClosesTheConnection`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#theConnectionCapPerAddressRefusesTheExcessWithErrRateLimit`
- **Category:** integration, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-006 — X-Forwarded-For is believed only from a trusted proxy, and then its right-most untrusted entry is the client

- **Priority:** P0
- **Area / module:** hub / `:server:foundation`
- **Source of the requirement:** REV-01 (one client-address resolver), ADR-127
- **Enforced at:** `server/foundation/src/main/kotlin/com/transfer/flash/server/http/ClientAddress.kt:45`
- **Preconditions:** a trusted-proxy list
- **Input:** a header from an untrusted peer; a chain with prepended forged entries; malformed entries; X-Forwarded-Proto
- **Expected output / state change:** untrusted peers' headers ignored; the right-most untrusted entry wins; https believed only from a trusted proxy
- **Prohibited:** a client escaping a rate limit by forging the header
- **Failure conditions:** malformed entries fail fast
- **Boundaries:** IPv6 counted by /64, mapped IPv4 by its IPv4
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/auth/AbuseControlsTest.kt#forwardedHeadersAreIgnoredFromAnUntrustedPeer`, `server/src/test/kotlin/com/transfer/flash/server/auth/AbuseControlsTest.kt#theRightmostUntrustedEntryWinsSoPrependedEntriesDoNotForge`, `server/src/test/kotlin/com/transfer/flash/server/auth/AbuseControlsTest.kt#withNoTrustedProxyNothingIsBelievedAndMalformedEntriesFailFast`, `server/src/test/kotlin/com/transfer/flash/server/auth/AbuseControlsTest.kt#httpsIsBelievedOnlyFromATrustedProxy`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#anUntrustedPeerCannotEscapeTheCapByForgingXForwardedFor`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/ClientAddressPropertyTest.kt#the resolved client is never a trusted proxy when an untrusted hop exists`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/TrustedProxyListTest.kt#a wrong entry is refused when the hub starts`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/TrustedProxyListTest.kt#a block covers exactly its own range`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/TrustedProxyListTest.kt#a chain of only trusted proxies gives its first entry and an empty one gives the caller`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/TrustedProxyListTest.kt#only a trusted proxy can say that the browser used https and its own entry is the last`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/TrustedProxyListTest.kt#limits count an IPv6 network as one client`
- **Category:** unit, security, property
- **Status:** COVERED
- **Mutation:** CAUGHT (`chain.asReversed()` -> `chain` in `ClientAddress.kt:48` failed 2/3 in `ClientAddressPropertyTest`); CAUGHT (a wider block, the first instead of the last entry, ignoring the chain, a wrong prefix and a narrower IPv6 network each failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### HUB-R-007 — Request paths are canonicalised before routing and authorisation; a path with no honest reading is refused

- **Priority:** P0
- **Area / module:** hub / `:server:foundation`
- **Source of the requirement:** REV-02 (canonical request paths); owner answer A-3 (2026-12-30)
- **Enforced at:** `server/foundation/src/main/kotlin/com/transfer/flash/server/http/RequestPathGuard.kt:42`
- **Preconditions:** none
- **Input:** encoded letters, duplicate slashes, dot segments, encoded separators, encoded `?` and `#`, NUL, overlong UTF-8, double encoding
- **Expected output / state change:** the same path the router matches; refused (null) for traversal, encoded separators and an encoded `?` or `#`; the result of a result is itself
- **Prohibited:** `/api/%2e%2e/admin` reaching `/admin`
- **Failure conditions:** null
- **Boundaries:** `/`
- **Tests:** `server/foundation/src/test/kotlin/com/transfer/flash/server/http/CanonicalPathTest.kt#encodedLettersAndDuplicateSlashesFoldToTheSamePathTheRouterMatches`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/CanonicalPathTest.kt#aPathWithNoHonestReadingIsRefused`, `server/foundation/src/test/kotlin/com/transfer/flash/server/http/CanonicalPathPropertyTest.kt#a canonical path is a fixed point and never holds a dot segment, an empty segment or an escape`
- **Category:** unit, security, property
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting `%3f` and `%23` failed 1/3 in `CanonicalPathTest` and 1/2 in `CanonicalPathPropertyTest`; `".." -> out += decoded` in `RequestPathGuard.kt:47` failed 2/3 in `CanonicalPathPropertyTest`)
- **Last verified:** 2026-12-30, PASS (`:server:foundation:test` 56/0/0)

### HUB-R-008 — Mailbox rows that cannot be opened are quarantined, skipped, and do not count against either quota

- **Priority:** P1
- **Area / module:** hub / `:server:messaging`
- **Source of the requirement:** ADR-223, RLY-01 (ADR-222)
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/mailbox/MailboxQueue.kt:257`, `server/messaging/src/main/kotlin/com/transfer/flash/server/mailbox/MailboxQueue.kt:330`
- **Preconditions:** rows with unreadable payloads
- **Input:** a drain; a quota check; stats
- **Expected output / state change:** the page is filled from rows behind them; the sender is told DROPPED; quotas exclude them; disk totals include them
- **Prohibited:** a full page of bad rows ending the drain; a resend swallowed as a duplicate
- **Failure conditions:** a failed quarantine write reaches the caller
- **Boundaries:** a full page of unreadable rows
- **Tests:** `server/messaging/src/test/kotlin/com/transfer/flash/server/mailbox/MailboxQuarantineTest.kt#quarantinedRowsDoNotCountAgainstTheRecipientQuota`, `server/messaging/src/test/kotlin/com/transfer/flash/server/mailbox/MailboxQuarantineTest.kt#quarantinedRowsDoNotCountAgainstTheSendersQuota`, `server/messaging/src/test/kotlin/com/transfer/flash/server/mailbox/MailboxQuarantineTest.kt#aFullPageOfUnreadableRowsDoesNotEndTheDrain`, `server/messaging/src/test/kotlin/com/transfer/flash/server/mailbox/MailboxQuarantineTest.kt#aResendOfAQuarantinedMessageIdIsNotSwallowedAsADuplicate`, `server/messaging/src/test/kotlin/com/transfer/flash/server/mailbox/MailboxQuarantineTest.kt#aFailedQuarantineWriteReachesTheCallerInsteadOfLoopingSilently`
- **Category:** integration, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-009 — A hub file above the plaintext limit is refused; the sealing tags do not count against it

- **Priority:** P1
- **Area / module:** hub / `:server:files`
- **Source of the requirement:** ADR-215 (D8–D13)
- **Enforced at:** `server/files/src/main/kotlin/com/transfer/flash/server/files/FileStore.kt:60`
- **Preconditions:** limits (default 50 MB per file)
- **Input:** a file of exactly the limit plus its tags; one byte more
- **Expected output / state change:** the first is accepted, the second refused
- **Prohibited:** a 50 MB file refused because of its tags
- **Failure conditions:** a too-large refusal
- **Boundaries:** exact limit
- **Tests:** `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#aFileAboveTheLimitIsRefused`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#theLimitIsThePlaintextSizeSoTheSealingTagsDoNotCountAgainstIt`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-010 — Only a hub file's sender uploads or cancels it; a stranger is told nothing exists; a group roster is re-checked on every read

- **Priority:** P0
- **Area / module:** hub / `:server:files`
- **Source of the requirement:** ADR-215, ADR-217
- **Enforced at:** `server/files/src/main/kotlin/com/transfer/flash/server/files/FileStore.kt:202`, `server/files/src/main/kotlin/com/transfer/flash/server/files/FileStore.kt:85`
- **Preconditions:** an upload by A to B or to a group
- **Input:** C uploads, cancels, reads metadata or a chunk; a member removed from the group reads
- **Expected output / state change:** forbidden for C, without revealing the file; a removed member can no longer read
- **Prohibited:** a recipient reading before the file is ready; an outsider learning a file id exists
- **Failure conditions:** not found / forbidden
- **Boundaries:** a cancelled upload still answers not found to the recipient
- **Tests:** `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#onlyTheSenderMayUploadOrCancel`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#aStrangerToAnUploadingFileIsForbiddenNotToldItExists`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#anOutsiderCannotReadMetadataOrAChunk`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#aGroupFileIsReadableByItsMembersAndTheRosterIsCheckedLive`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#aRecipientCannotReadBeforeTheFileIsReady`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-011 — A file id that is not pure lower-case hex can never become a path; chunk size and hash are enforced

- **Priority:** P0
- **Area / module:** hub / `:server:files`
- **Source of the requirement:** ADR-215; AGENTS.md §19
- **Enforced at:** `server/files/src/main/kotlin/com/transfer/flash/server/files/FileStore.kt:244`
- **Preconditions:** none
- **Input:** ids with `..`, separators, upper case; a chunk of the wrong size or hash; a replay with other bytes
- **Expected output / state change:** refused; a byte-identical replay stores nothing; different bytes conflict
- **Prohibited:** a write outside `<dataDir>/files/<fileId>/`
- **Failure conditions:** refusal
- **Boundaries:** last chunk length
- **Tests:** `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#anIdThatIsNotPureLowerHexCannotBecomeAPath`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#aChunkOfTheWrongSizeOrHashIsRefused`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#aChunkReplayWithTheSameBytesStoresNothingAndDifferentBytesConflict`, `server/files/src/test/kotlin/com/transfer/flash/server/files/FileStoreTest.kt#theChunkArithmeticIsEnforced`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-012 — An announcement edit with a stale expectedSeq is refused with 409

- **Priority:** P1
- **Area / module:** hub / `:server:announcements`, `:server:admin`
- **Source of the requirement:** Plan A3 (optimistic locking); docs/protocol.md
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/AnnouncementAdminRoutes.kt:296`
- **Preconditions:** an announcement at seq n
- **Input:** an update carrying seq n−1
- **Expected output / state change:** 409; the stored item unchanged
- **Prohibited:** a lost update
- **Failure conditions:** 409 Conflict
- **Boundaries:** concurrent updates
- **Tests:** `server/announcements/src/test/kotlin/com/transfer/flash/server/announcements/AnnouncementStoreTest.kt#optimisticConcurrencyOnUpdate`, `server/announcements/src/test/kotlin/com/transfer/flash/server/announcements/AnnouncementRoutesTest.kt#optimisticConcurrencyConflictReturns409`
- **Category:** integration, concurrency
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-013 — At most 3 pinned announcements per scope (organisation, each department)

- **Priority:** P1
- **Area / module:** hub / `:server:announcements`, `:server:admin`
- **Source of the requirement:** Plan A3; docs/protocol.md "409 ERR_PIN_LIMIT"; owner answer A-2 (2026-12-30)
- **Enforced at:** `server/announcements/src/main/kotlin/com/transfer/flash/server/announcements/AnnouncementRoutes.kt:217`, `server/admin/src/main/kotlin/com/transfer/flash/server/admin/AnnouncementAdminRoutes.kt:242`
- **Preconditions:** 3 pinned in a scope
- **Input:** a 4th pin at creation or through `/pin`, or an edit that pins
- **Expected output / state change:** refused with 409 ERR_PIN_LIMIT by the device API and by the console; the console page says the list is full, not that somebody else edited it
- **Prohibited:** a 4th pin stored
- **Failure conditions:** ERR_PIN_LIMIT
- **Boundaries:** pins in another department do not count
- **Tests:** `server/announcements/src/test/kotlin/com/transfer/flash/server/announcements/AnnouncementStoreTest.kt#pinLimitsEnforcedPerScope`, `server/announcements/src/test/kotlin/com/transfer/flash/server/announcements/AnnouncementRoutesTest.kt#pinLimitEnforcedAtMaxThree`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AnnouncementAdminRoutesTest.kt#aFourthPinIsRefusedWith409AndTheLimitCode`
- **Category:** integration
- **Status:** COVERED
- **Note:** the page's wording is covered by `server/admin/admin-ui-tests/announcements.test.mjs` (Node, not run by Gradle).
- **Mutation:** CAUGHT (answering 400 in the three console routes failed the new test; ignoring the code in `announcement-errors.js` failed the Node test)
- **Last verified:** 2026-12-30, PASS (`:server:admin:test` 224/0/0; `:server:announcements:test` 55/0/0; console Node tests 149/0)

### HUB-R-014 — The admin audit log is hash-chained and signed; tampering, rewriting without the key, and truncating the tail are detected

- **Priority:** P0
- **Area / module:** hub / `:server:admin`
- **Source of the requirement:** REV-12 (audit chain v2), ADR-127
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/AuditLogger.kt:227`
- **Preconditions:** a log with entries
- **Input:** an edited record; a separator moved across a field; a chain rewritten without the key; a cut tail
- **Expected output / state change:** `verifyChain` reports the break
- **Prohibited:** a silent rewrite
- **Failure conditions:** verification fails
- **Boundaries:** records written before the length-prefixed hash still verify
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AuditLoggerTest.kt#entriesAreChainedAndATamperedRecordIsDetected`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AuditLoggerTest.kt#aSeparatorInsideAFieldCanNotBeMovedAcrossAFieldBoundary`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AuditLoggerTest.kt#anAttackerWhoRewritesTheChainWithoutTheKeyIsCaughtBySignatures`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AuditLoggerTest.kt#truncatingTheTailIsDetectedThroughASignedAnchor`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-015 — A step-up proof authorises exactly one action, for one target, administrator and console session, and is verified with the registry key

- **Priority:** P0
- **Area / module:** hub / `:server:admin`
- **Source of the requirement:** docs/security.md (admin step-up)
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/StepUpAuth.kt:178`, `server/admin/src/main/kotlin/com/transfer/flash/server/admin/StepUpAuth.kt:269`
- **Preconditions:** an administrator with an enrolled device
- **Input:** a valid proof reused; a proof for another action or target; from another session; with a client-supplied key; after revocation
- **Expected output / state change:** one action authorised; every other use refused
- **Prohibited:** a replayed or transplanted proof
- **Failure conditions:** refusal; challenges expire
- **Boundaries:** a revoked device stops working immediately
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/StepUpAuthTest.kt#aProofSignedByTheEnrolledDeviceAuthorisesExactlyOneAction`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/StepUpAuthTest.kt#theVerifyingKeyIsTheRegistryKeyNotAnythingTheClientSupplies`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/StepUpAuthTest.kt#aProofIsBoundToTheActionTheTargetAndTheAdministrator`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/StepUpAuthTest.kt#aProofMadeInOneConsoleSessionIsRefusedInAnother`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/StepUpAuthTest.kt#aRevokedOrUnenrolledDeviceStopsWorkingImmediately`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-016 — State-changing console requests need a matching CSRF token and an allowed Origin

- **Priority:** P0
- **Area / module:** hub / `:server:foundation`
- **Source of the requirement:** docs/security.md (console)
- **Enforced at:** `server/foundation/src/main/kotlin/com/transfer/flash/server/http/CsrfGuard.kt:43`
- **Preconditions:** a signed-in console session
- **Input:** a POST without the token, with a wrong token, from another Origin; a GET
- **Expected output / state change:** safe methods pass; state changes need the matching token
- **Prohibited:** cross-site state changes
- **Failure conditions:** BAD_ORIGIN or missing-token refusal
- **Boundaries:** a tenant console's cookie is scoped to its own path
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/auth/AbuseControlsTest.kt#safeMethodsPassAndStateChangesNeedAMatchingToken`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminCookieScopeTest.kt#aTenantConsoleHasItsOwnCookieScopedToItsOwnPath`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-017 — No setup token, password, TOTP seed, session id or recovery code is ever logged; secrets at rest are sealed and bound to their context

- **Priority:** P0
- **Area / module:** hub / `:server`, `:server:foundation`
- **Source of the requirement:** REV-03, REV-11 (data at rest, log hygiene); AGENTS.md §24
- **Enforced at:** `server/foundation/src/main/kotlin/com/transfer/flash/server/security/SecretBox.kt:28`, `server/foundation/src/main/kotlin/com/transfer/flash/server/security/SecretBox.kt:39`
- **Preconditions:** a hub run through setup and sign-in
- **Input:** the captured logs; a sealed value opened under another context
- **Expected output / state change:** none of the secrets appear in the logs; the box refuses another context; the key file is owner-only and never silently replaced
- **Prohibited:** a secret in a log line or a plaintext TOTP seed in the database
- **Failure conditions:** a missing password file refuses to start
- **Boundaries:** legacy plaintext seeds are migrated
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/LogHygieneTest.kt#noSetupTokenPasswordSeedSessionOrRecoveryCodeIsEverLogged`, `server/src/test/kotlin/com/transfer/flash/server/auth/DataAtRestTest.kt#theSecretBoxSealsAuthenticatesAndBindsTheValueToItsContext`, `server/src/test/kotlin/com/transfer/flash/server/auth/DataAtRestTest.kt#theKeyFileIsCreatedOwnerOnlyReusedAndNeverSilentlyReplaced`, `server/src/test/kotlin/com/transfer/flash/server/auth/DataAtRestTest.kt#authenticatorSeedsAreSealedInTheDatabaseFileAndLegacyPlaintextIsMigrated`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### HUB-R-018 — Every REST route the hub answers is in docs/protocol-routes.txt, and the master-only routes are in docs/master-routes.txt

- **Priority:** P1
- **Area / module:** hub / `:server`
- **Source of the requirement:** REV (route table contract)
- **Enforced at:** `server/src/test/kotlin/com/transfer/flash/server/core/RouteTableContractTest.kt:33`
- **Preconditions:** a running hub
- **Input:** the server's route list
- **Expected output / state change:** equal to the checked-in list
- **Prohibited:** an undocumented route
- **Failure conditions:** the test fails on any difference
- **Boundaries:** routes only a master-run hub answers
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/core/RouteTableContractTest.kt#theCheckedInRouteListEqualsTheRoutesTheServerAnswers`, `server/src/test/kotlin/com/transfer/flash/server/core/RouteTableContractTest.kt#theRoutesOnlyAMasterRunHubAnswersAreListedInTheMasterRouteFile`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)
### HUB-R-019 — While stored messages cannot be read the hub tries again, loses and repeats nothing, and ends the connection after five tries

- **Priority:** P0
- **Area / module:** hub / `:server:messaging`
- **Source of the requirement:** REL-02; REL-05; ERROR-1196
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:659`, `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:665`
- **Preconditions:** —
- **Input:** a device connects while the database is away, for a moment, halfway through or for good
- **Expected output / state change:** the messages in order once it is back; otherwise a closed connection, so the device connects again and starts over
- **Prohibited:** a device that is online without its stored messages; live messages before older ones
- **Failure conditions:** —
- **Boundaries:** four failures: still trying; five: closed
- **Tests:** `server/messaging/src/test/kotlin/com/transfer/flash/server/relay/RelayMailboxUnreadableTest.kt#storedMessagesArriveOnceTheMailboxCanBeReadAgain`, `server/messaging/src/test/kotlin/com/transfer/flash/server/relay/RelayMailboxUnreadableTest.kt#aReadThatFailsHalfwayRepeatsNothing`, `server/messaging/src/test/kotlin/com/transfer/flash/server/relay/RelayMailboxUnreadableTest.kt#aMailboxThatStaysUnreadableEndsTheConnectionAfterFiveTries`
- **Category:** failure, recovery
- **Status:** COVERED
- **Mutation:** CAUGHT (giving up at the first failure failed two; starting over after a failure repeated two messages and failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUB-R-020 — A device that the hub drops is told so, also when it was silent

- **Priority:** P1
- **Area / module:** hub / `:server:messaging`
- **Source of the requirement:** REL-02; REL-05; ERROR-1196
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelaySession.kt:298`
- **Preconditions:** —
- **Input:** the hub ends a session because it is too slow or its messages cannot be read
- **Expected output / state change:** a close to the device; then the session lets go of everything
- **Prohibited:** a device that believes it is connected until it next sends something
- **Failure conditions:** —
- **Boundaries:** a stuck connection: the send limit ends the wait
- **Tests:** `server/messaging/src/test/kotlin/com/transfer/flash/server/relay/RelayMailboxUnreadableTest.kt#aMailboxThatStaysUnreadableEndsTheConnectionAfterFiveTries`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aSilentDeviceTheHubDropsLearnsOfItAtOnce`
- **Category:** concurrency, recovery
- **Status:** COVERED
- **Mutation:** CAUGHT (letting go before the close was out failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## AUTH — Signing in to a hub and its console

### AUTH-R-001 — A sign-in challenge is 32 random bytes, works once and only for 60 seconds

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:175`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:178`
- **Preconditions:** —
- **Input:** a challenge from `GET /auth/challenge`
- **Expected output / state change:** a second use, or one after 60,000 ms, is refused
- **Prohibited:** accepting a recorded sign-in again
- **Failure conditions:** —
- **Boundaries:** exactly 60,000 ms works; 60,001 ms does not
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuthTest.kt#aChallengeWorksForSixtySecondsAndNotAMillisecondLonger`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuthTest.kt#aChallengeIs32RandomBytesAndNeverRepeats`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuthTest.kt#testSingleUseNonceReplayRejection`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (a limit 1 ms longer failed the 60-second test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-002 — A sign-in signature counts only for this organisation, this challenge, this device and this certificate

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:228`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:244`
- **Preconditions:** —
- **Input:** a signature by the right key over other values, or by another key
- **Expected output / state change:** `ERR_AUTH`
- **Prohibited:** using a signature made for another organisation or another challenge
- **Failure conditions:** —
- **Boundaries:** each signed value changed alone
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuthTest.kt#aSignatureMadeForSomethingElseIsRefused`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuthTest.kt#testBadSignatureRejection`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayHandshakeContractTest.kt#badSignatureIsRefusedWithErrAuthAndNoSession`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting any signature failed all three tests)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-003 — A certificate from another organisation, an expired one and a revoked one are each refused with their own code

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:206`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:219`
- **Preconditions:** —
- **Input:** a relay handshake or `POST /auth/verify`
- **Expected output / state change:** `ERR_AUTH`, `ERR_EXPIRED` or `ERR_REVOKED`; no session
- **Prohibited:** a session for any of them
- **Failure conditions:** —
- **Boundaries:** 60 s of clock skew at both ends
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/relay/RelayHandshakeContractTest.kt#certificateFromAForeignRootIsRefused`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayHandshakeContractTest.kt#expiredCertificateIsRefusedWithErrExpired`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayHandshakeContractTest.kt#revokedCertificateIsRefusedWithErrRevokedAndTheClientStopsRetrying`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (refusing only revoked certificates failed the foreign-root and expired tests)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-004 — The role and department of a signed-in device come from the hub's registry, not from its certificate

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:260`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuth.kt:271`
- **Preconditions:** —
- **Input:** a valid certificate whose device was moved, removed or never listed
- **Expected output / state change:** the registry's role and department; no registry row or a removed device is refused
- **Prohibited:** rights the certificate still names
- **Failure conditions:** —
- **Boundaries:** a move to no department
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/RegistryPrincipalTest.kt#aMovedDeviceCarriesTheRegistryDepartmentWithItsOldCertificate`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/RegistryPrincipalTest.kt#aValidCertificateWithoutARegistryRowIsRefused`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/RegistryPrincipalTest.kt#aRevokedOrUnenrolledRegistryRowIsRefused`
- **Category:** authorization
- **Status:** COVERED
- **Mutation:** CAUGHT (taking the department from the certificate failed the moved-device test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-005 — A move or a removal that happens during a sign-in takes effect on that sign-in

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/BearerTokenStore.kt:60`, `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:856`, `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:852`
- **Preconditions:** —
- **Input:** the console changes the device after the hub read the registry and before the token or connection exists
- **Expected output / state change:** the token names the new department; the connection is closed and the device signs in again; a removed device gets neither
- **Prohibited:** keeping the old department, or staying connected and only listening
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/RegistryPrincipalTest.kt#aMoveDuringASignInGivesATokenForTheNewDepartment`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/RegistryPrincipalTest.kt#aDeviceThatLeavesDuringASignInGetsNoToken`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayHandshakeContractTest.kt#aDeviceRevokedWhileItSignsInIsDisconnectedWithoutSendingAnything`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayHandshakeContractTest.kt#aDeviceMovedWhileItSignsInReconnectsUnderItsNewDepartment`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (all four tests failed on the code before `ERROR-1175`)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-006 — A sign-in token is 32 random bytes, lives 15 minutes, and the hub keeps only its hash

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/BearerTokenStore.kt:47`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/BearerTokenStore.kt:73`
- **Preconditions:** —
- **Input:** a verified sign-in
- **Expected output / state change:** a token that resolves until its end
- **Prohibited:** keeping the token itself in memory
- **Failure conditions:** —
- **Boundaries:** works at its end, not 1 ms later
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/BearerTokenStoreTest.kt#aTokenIs32RandomBytesAndTheStoreHoldsOnlyItsHash`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/BearerTokenStoreTest.kt#aTokenWorksUpToItsExpiryAndNotAfter`, `server/src/test/kotlin/com/transfer/flash/server/e2e/E2eDirectoryContractTest.kt#theBearerHandshakeReturnsAPrincipalAndTheTtlTheClientCounts`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (keeping the token itself failed the hash test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-007 — A token stops working the moment its device is revoked or moved

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/BearerTokenStore.kt:77`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/DepartmentTransition.kt:28`
- **Preconditions:** —
- **Input:** a live token
- **Expected output / state change:** the next request is refused
- **Prohibited:** waiting for the 15 minutes to end
- **Failure conditions:** —
- **Boundaries:** other devices keep theirs
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#aBearerTokenDiesTheMomentItsDeviceIsRevokedEvenWithoutAKick`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/BearerTokenStoreTest.kt#revokingADeviceEndsAllItsTokensAndNoOneElses`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminConsoleApiTest.kt#movingADeviceToAnotherDepartmentDropsItsBearersAndKicksItsSessionOnce`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (without the revocation check, and without dropping tokens on a move, one test each failed)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-008 — Every /api/v1 address refuses a caller without a valid token, except the documented public ones

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ApiGate.kt:53`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/ApiGate.kt:71`
- **Preconditions:** —
- **Input:** no token, or a made-up one with a claimed `X-Device-Id`
- **Expected output / state change:** `401 ERR_AUTH`
- **Prohibited:** believing a claimed device id or department
- **Failure conditions:** —
- **Boundaries:** the whole route table, read from the running hub
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/core/RouteTableContractTest.kt#everyApiRouteRefusesACallerWithoutAValidTokenExceptThePublicOnes`
- **Category:** authorization
- **Status:** COVERED
- **Mutation:** CAUGHT (believing `X-Device-Id` for an unknown token failed the route test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-009 — Sign-in attempts are limited per device and per address

- **Priority:** P1
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/AuthRoutes.kt:174`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/AuthRoutes.kt:163`
- **Preconditions:** —
- **Input:** many `POST /auth/verify`
- **Expected output / state change:** `429` with `Retry-After` after 5 per device or 600 per address
- **Prohibited:** one device locking out the others behind the same address
- **Failure conditions:** —
- **Boundaries:** one more every 5 s
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/AuthVerifyRateLimitTest.kt#oneDeviceIsStillLimitedToItsOwnBurst`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/AuthVerifyRateLimitTest.kt#twoHundredDevicesBehindOneAddressAreNotLimitedByEachOther`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/AuthVerifyRateLimitTest.kt#theDeviceBucketRefillsOneTokenEveryFiveSeconds`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/AuthVerifyRateLimitTest.kt#madeUpDeviceIdsCannotBeUsedToBypassTheAddressCeiling`
- **Category:** abuse
- **Status:** COVERED
- **Mutation:** CAUGHT (no limit per device failed the burst and refill tests)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-010 — A device keeps at most 8 tokens, and a full store drops the tokens closest to their end

- **Priority:** P1
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/BearerTokenStore.kt:36`, `server/identity/src/main/kotlin/com/transfer/flash/server/auth/BearerTokenStore.kt:42`
- **Preconditions:** —
- **Input:** a ninth sign-in, or a full store
- **Expected output / state change:** the oldest token goes; expired ones go first
- **Prohibited:** one device pushing out the others
- **Failure conditions:** —
- **Boundaries:** 8
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/BearerTokenStoreTest.kt#aDeviceKeepsItsEightNewestTokens`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/BearerTokenStoreTest.kt#aFullStoreForgetsEveryExpiredTokenBeforeALiveOne`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/BearerTokenStoreTest.kt#aFullStoreOfLiveTokensDropsTheOnesClosestToTheirEnd`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/BearerTokenStoreCapTest.kt#aNoisyDeviceReplacesItsOwnOldestTokensAndLeavesOthersAlone`
- **Category:** abuse
- **Status:** COVERED
- **Mutation:** CAUGHT (a limit of 9 failed both limit tests)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-011 — A refused sign-in answers a fixed sentence and never says which check failed

- **Priority:** P1
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/AuthRoutes.kt:205`
- **Preconditions:** —
- **Input:** any refused `POST /auth/verify`
- **Expected output / state change:** the code and its fixed sentence
- **Prohibited:** telling a stranger what to change
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuthTest.kt#verifyRouteRejectsABadSignatureWithAFixedSentence`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (answering the internal reason failed the test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-012 — A live connection ends when the certificate that opened it ends

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:165`, `server/messaging/src/main/kotlin/com/transfer/flash/server/relay/RelayFrameRouter.kt:1008`
- **Preconditions:** —
- **Input:** a connected device whose certificate or delegation runs out
- **Expected output / state change:** `ERR_EXPIRED`, then the connection closes
- **Prohibited:** a connection that outlives its certificate
- **Failure conditions:** —
- **Boundaries:** with and without traffic
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#aConnectedSessionIsClosedWithErrExpiredWhenItsCertificateEnds`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayDeliveryContractTest.kt#anExpiredSessionThatKeepsTalkingIsCutOffAtItsNextFrame`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (without either check both tests failed)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-013 — A certificate is renewed only inside its window, for the same key, with a new serial, and never for a removed device

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/EnrollmentService.kt:372`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubSession.kt:292`
- **Preconditions:** —
- **Input:** `POST /enroll/renew`
- **Expected output / state change:** a new certificate; the app stores it only after the checks of enrolment
- **Prohibited:** a renewal that swaps the key or the organisation
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#renewalIssuesANewSerialInsideTheWindowAndNeverForARevokedOrUnenrolledDevice`, `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#aRevokedCertificateCannotRenewWhileItsDeviceIsStillEnrolled`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSessionTest.kt#renewalBeforeTheWindowSendsNothing`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSessionTest.kt#renewalThatSwapsTheOrganisationRootIsRejected`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSessionTest.kt#renewalThatBindsAnotherDeviceKeyIsRejected`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSessionTest.kt#renewalThatKeepsTheSameSerialIsRejected`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (ignoring the window, and renewing a revoked device, failed one test each)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-014 — The app signs nothing for a hub that is not the organisation it joined

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubSession.kt:260`
- **Preconditions:** —
- **Input:** a hub that names another organisation
- **Expected output / state change:** the app refuses it before it signs
- **Prohibited:** giving a signature to a stranger
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSessionTest.kt#aHubThatIsNotThePinnedOrganisationGetsNothingSigned`, `server/src/test/kotlin/com/transfer/flash/server/relay/RelayHandshakeContractTest.kt#clientRefusesAHubWhoseRealmIsNotThePinnedOne`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting any organisation id failed the test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-015 — After a hub restart the app waits a random 0 to 30 seconds and signs in once for all callers

- **Priority:** P1
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubSession.kt:182`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubSession.kt:192`
- **Preconditions:** —
- **Input:** several calls refused with the same token
- **Expected output / state change:** one new sign-in; the others use its token
- **Prohibited:** every device signing in at the same second
- **Failure conditions:** —
- **Boundaries:** the first sign-in after a start does not wait
- **Tests:** `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSessionTest.kt#callersRefusedWithTheSameTokenSignInOnce`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/HubSessionTest.kt#theFirstSignInWaitsForNoJitterButARefusedLiveTokenDoes`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (signing in again for every caller, and no random wait, failed one test each)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-016 — An invite works once, needs proof of the device's key, and is stored only as a hash

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/auth/EnrollmentService.kt:272`
- **Preconditions:** —
- **Input:** enrolling with an invite
- **Expected output / state change:** one device enrols, also when several try at once
- **Prohibited:** spending the invite on a request without proof
- **Failure conditions:** —
- **Boundaries:** 8 at once
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#anInviteCanBeUsedByExactlyOneOfManyConcurrentEnrolments`, `server/src/test/kotlin/com/transfer/flash/server/auth/RevocationAndEnrolmentTest.kt#inviteSecretsAreStoredHashedOnly`, `server/identity/src/test/kotlin/com/transfer/flash/server/auth/ChallengeResponseAuthTest.kt#enrolmentRequiresValidProofOfPossessionAndDoesNotBurnTheToken`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting an enrolment without proof failed the test)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-017 — Console sign-in locks after five failures for 15 minutes, says the same for unknown names, and takes a code once

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/AdminAuthService.kt:163`, `server/admin/src/main/kotlin/com/transfer/flash/server/admin/AdminAuthService.kt:593`
- **Preconditions:** —
- **Input:** wrong passwords or codes
- **Expected output / state change:** the sixth attempt is refused even with the right password
- **Prohibited:** more guesses by asking in parallel
- **Failure conditions:** —
- **Boundaries:** the fifth failure; a restart
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#fifthFailureReportsZeroAttemptsAndTheSixthIsLockedEvenWithTheRightPassword`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#theAttemptIsCountedBeforeTheSecretIsCheckedSoParallelGuessesCannotOutrunTheCounter`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#unknownAndKnownUsersGetTheSameAnswerAndTheSameLockout`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#lockoutsPersistAcrossARestart`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#aTotpCodeCanLogInOnlyOnce`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (a sixth attempt, and ignoring the lock, failed five tests)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### AUTH-R-018 — A console session is stored only as a hash and ends after 30 idle minutes, after 2 hours, or with a new password

- **Priority:** P0
- **Area / module:** hub sign-in / `:server:identity`, `:server:messaging`, `:server:admin`, `:core:enterprise`
- **Source of the requirement:** docs/protocol.md (organisation hub, sign-in)
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/AdminAuthService.kt:160`, `server/admin/src/main/kotlin/com/transfer/flash/server/admin/AdminAuthService.kt:662`
- **Preconditions:** —
- **Input:** a signed-in administrator
- **Expected output / state change:** the session is refused afterwards
- **Prohibited:** a session that outlives a password change or a disabled administrator
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#sessionsExpireByLifetimeAndByIdleTime`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#sessionsAreStoredHashedExpireAndAreCappedPerAdministrator`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#changingAPasswordSignsTheAdministratorOutEverywhere`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/AdminAuthServiceTest.kt#disablingAnAdministratorKillsTheirSessionsAndTheLastOneCannotBeDisabled`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (without the idle limit the expiry test failed)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

---

## HUBC — The app's side of the company hub

### HUBC-R-001 — Joining is refused unless the hub proves it is the invited organisation and the certificate is for this device and key

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubCredentialVerifier.kt:55`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubCredentialVerifier.kt:65`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubCredentialVerifier.kt:66`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubCredentialVerifier.kt:70`
- **Preconditions:** —
- **Input:** the hub's answer to an enrolment
- **Expected output / state change:** credentials are stored in one step, or a plain reason is shown and nothing is stored
- **Prohibited:** trusting a root the invite did not name
- **Failure conditions:** —
- **Boundaries:** an invite without a root pin is refused before any request
- **Tests:** `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#rootThatDoesNotMatchThePinIsRefusedAndNothingIsStored`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#aHubThatNamesNoServerIdAndPresentsAnotherRootIsRefused`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#aHubThatLiesAboutItsServerIdButPresentsAnotherRootIsStillRefused`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#certificateForAnotherDeviceIdIsRefused`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#certificateBoundToAnotherKeyIsRefused`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#forgedIssuerSignatureIsRefused`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#expiredCertificateIsRefused`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnrollmentTrustTest.kt#blankPinIsRefusedBeforeAnyRequestIsSent`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (any root failed two; any device id failed one; any key failed one; no chain check failed two)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-002 — Someone is a colleague only while the stored list is at most its grace period old and the clock has not gone back

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolver.kt:346`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolver.kt:349`
- **Preconditions:** —
- **Input:** the hub cannot be reached
- **Expected output / state change:** colleagues keep working until the grace period ends, then stop
- **Prohibited:** trusting an old list for ever, or by setting the clock back
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolverTest.kt#ORGT_U24_lease_evaluation_handles_valid_expiring_expired_and_clock_rollback`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolverTest.kt#ORGT_MUTATION_2_isOrgPeer_failsIfLeaseIgnored`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (twice the grace failed one; ignoring a clock set back failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-003 — A colleague is trusted only with the key in the signed list; a key the person paired by hand is never replaced

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolver.kt:310`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolver.kt:315`
- **Preconditions:** —
- **Input:** a device whose stored key differs from the list
- **Expected output / state change:** not a colleague on this connection; a key seen only once is replaced for the next
- **Prohibited:** replacing a paired or vouched key
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolverTest.kt#ORGT_U21_binding_check_validates_pin_matching_statement_fingerprint`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolverTest.kt#ORGT_U22_tofu_pin_replacement_under_rule_3_2_fails_closed_then_binds_matching_session`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolverTest.kt#ORGT_U23_paired_or_vouched_pins_are_never_replaced`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (replacing every key failed one; any key failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-004 — A colleague the hub removed loses access at once, also offline, and pairing by hand stays

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolver.kt:287`
- **Preconditions:** —
- **Input:** the hub's signed removal list
- **Expected output / state change:** the device is no longer a colleague
- **Prohibited:** waiting for the next full sync, or ending a pairing the person made
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgPeerResolverTest.kt#learnedRevocationDisablesOrgPathsWithoutTouchingManualTrust`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (ignoring the list failed the test)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-005 — A member the hub cannot prove is dropped; a page with no provable member fails the sync

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySync.kt:388`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySync.kt:419`
- **Preconditions:** —
- **Input:** a page with changed or unsigned member entries
- **Expected output / state change:** the good entries are kept, the others are counted as failures
- **Prohibited:** showing someone the organisation did not sign
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U02 statement verification rejects wrong root, tampered signature, and invalid times`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U12 partial failure rules for tampered member statements`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U12c a page where no member can be proven fails the sync and keeps what is stored`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting such a page failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-006 — One device id with two different keys is dropped, and stays dropped for that sync

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySync.kt:405`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySync.kt:401`
- **Preconditions:** —
- **Input:** a list that names one device with two keys
- **Expected output / state change:** neither entry is stored, and an older stored one is deleted
- **Prohibited:** letting the last entry win
- **Failure conditions:** —
- **Boundaries:** keys in the order 1, 2, 1
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#Rule 8 conflict resolution drops both when same deviceId has two different keys in snapshot`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U57 Rule 8 stays in force for key sequence K1 K2 K1`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U58 a conflict on a delta sync deletes the row an earlier sync stored`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (letting the last one win failed one; clearing the conflict failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-007 — A sync is stored whole or not at all, and older facts never replace newer ones

- **Priority:** P1
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySync.kt:519`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySync.kt:643`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySync.kt:646`
- **Preconditions:** —
- **Input:** a sync that breaks off, or answers with an older version
- **Expected output / state change:** the stored list stays as it was
- **Prohibited:** a half-updated colleague list
- **Failure conditions:** —
- **Boundaries:** a full sync after a restored hub does replace
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U10 failure on second page leaves database untouched`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U43 a lower version never replaces a higher stored one and a group the hub drops is removed`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#ORGT-U43b after a full resync the hub's versions win even when lower (restored hub, epoch reset)`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgDirectorySyncTest.kt#SRVHUB-14 a truncated roster list keeps the stored roster of a group it does not mention (DIR-05)`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/OrgDirectoryDaoTest.kt#aSyncThatFailsAtItsLastStepLeavesTheOldListWhole`
- **Category:** persistence
- **Status:** COVERED
- **Mutation:** CAUGHT (taking the lower version failed one; dropping unmentioned groups failed one; storing without a transaction left half a sync on the real database and failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-008 — Leaving, or joining another organisation, wipes the stored colleagues first

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/OrgSnapshotCoordinator.kt:85`
- **Preconditions:** —
- **Input:** enrolment ends or changes, also while the app was closed
- **Expected output / state change:** the stored list and the colleagues in memory are gone
- **Prohibited:** showing one organisation's people in another
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgSnapshotCoordinatorTest.kt#ORGT-U51 not enrolled wipes the snapshot and never syncs`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgSnapshotCoordinatorTest.kt#ORGT-U52 unenrol and a different organisation both delete the snapshot before anything else`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/OrgSnapshotCoordinatorTest.kt#ORGT-U66 snapshot from another organisation is discarded at start even when app was not running at change`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (keeping a list found at start failed one; keeping it on a change failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-009 — A hub that cannot be read means "not known now", never "not a colleague"

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** review F-01
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubPeerDirectory.kt:454`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubPeerDirectory.kt:127`
- **Preconditions:** —
- **Input:** a failed lookup of a sender
- **Expected output / state change:** the message waits and is not acknowledged
- **Prohibited:** destroying a colleague's message because the hub had a fault
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubPeerDirectoryStandingTest.kt#aThrowingLookupIsUnavailable`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubPeerDirectoryStandingTest.kt#failedReadAfterAnEarlierSuccessIsUnavailableNotUnknown`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubPeerDirectoryStandingTest.kt#aConfirmedMissIsUnknownAndARecoveredHubThenFindsTheColleague`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/HubPeerDirectoryStandingTest.kt#withoutTheSingleIdRouteAFailedListingIsUnavailable`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (a failed lookup read as absent failed one; a failed list read as absent failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-010 — Being told "revoked" erases nothing until the hub's signed list names this device's certificate

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/EnterpriseHub.kt:817`
- **Preconditions:** —
- **Input:** a `FLASH_REVOKED` frame
- **Expected output / state change:** the app fetches the signed list; only a match wipes the credentials and the sealing key
- **Prohibited:** a hub, or someone posing as one, signing devices out by a word
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubTest.kt#aRevokedFrameWithoutAMatchingSignedListWipesNothing`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubTest.kt#aSignedRevocationListNamingThisCertificateWipesTheCredentialsAndKeepsTheNotice`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubTest.kt#aHashedListThatDoesNotHoldThisDevicesHashOrBelongsToAnotherOrganisationWipesNothing`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubSealingLifecycleTest.kt#anUnconfirmedRevokedFrameKeepsTheKey`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubSealingLifecycleTest.kt#aConfirmedRevocationWipesTheKeyWithoutCallingTheHub`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (believing the frame failed two)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-011 — The removal list only moves forward, survives a restart, and an unreadable one stops colleague access

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubRevocationCache.kt:77`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubRevocationCache.kt:84`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubRevocationCache.kt:45`
- **Preconditions:** —
- **Input:** an older, forged or damaged list
- **Expected output / state change:** the newest valid list stays in force
- **Prohibited:** bringing a removed device back with an old list
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/HubRevocationCacheTest.kt#highestVerifiedListSurvivesRestartAndScopeChange`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/HubRevocationCacheTest.kt#unavailableStorageDoesNotPublishAndCorruptStorageFailsClosed`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/HubRevocationCacheTest.kt#inFlightHubFetchCannotOverwriteGossipOrCrossOrganisations`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (taking an older list failed one; allowing access without a list failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-012 — A removal list from a nearby colleague is taken only if asked for, from an authenticated peer of the same organisation

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubRevocationGossip.kt:112`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubRevocationGossip.kt:77`
- **Preconditions:** —
- **Input:** a list sent over the local network
- **Expected output / state change:** checked like one from the hub, then stored and passed on
- **Prohibited:** changing anything for a stranger, another organisation or an unasked list
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/HubRevocationGossipTest.kt#aVerifiedPeerRequestsOneListAndCanRelayItAfterRestart`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/HubRevocationGossipTest.kt#aGenuineListOtherThanTheOneAskedForIsNotTaken`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/HubRevocationGossipTest.kt#wrongRootUnnegotiatedUnauthenticatedOversizeAndUnsolicitedFramesDoNotMutate`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (taking an unasked list failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-013 — A hub file counts as received only when every byte and its sender match the message

- **Priority:** P0
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfers.kt:836`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfers.kt:866`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfers.kt:867`
- **Preconditions:** —
- **Input:** a changed chunk, another file, another sender or a damaged local copy
- **Expected output / state change:** refused; a damaged local copy is fetched once more
- **Prohibited:** handing over a file that is not the one sent
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aTamperedChunkIsRefusedAndNothingIsHandedOver`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aHubThatDescribesAnotherFileIsNotBelieved`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aFileFromSomeoneOtherThanTheMessagesSenderIsRefused`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aWrongPlaintextHashInTheMessageFailsTheDownload`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aDamagedLocalCopyIsFetchedOnceMoreThenRefused`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#withoutAPlaintextHashTheSendersCiphertextHashStillCatchesADamagedLocalCopy`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (any sender failed one; no hash of the sealed file failed one; no hash of the file failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-014 — A hub transfer that was cut continues where it stopped, and only for the same file, hub and recipient

- **Priority:** P1
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfers.kt:358`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfers.kt:716`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfers.kt:502`
- **Preconditions:** —
- **Input:** a restart or a lost connection in the middle
- **Expected output / state change:** only the missing chunks go again, sealed with the same key
- **Prohibited:** mixing two versions of a file, or marking a chunk done before it is written
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aDownloadCutByTheNetworkFetchesOnlyTheMissingChunksNextTime`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#anUploadKilledMidRequestResumesWithTheSameKey`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aSourceThatChangedBetweenRunsEndsTheUploadInsteadOfMixingVersions`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#anUploadIsNotResumedAgainstAnotherHub`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#anUploadStartedForOneOrganisationIsNotResumedAgainstAnotherOnTheSameMaster`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aHalfDownloadFromOneOrganisationIsNotReusedForAnotherOnTheSameMaster`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/files/HubFileTransfersTest.kt#aChunkIsMarkedDoneOnlyAfterItsBytesAreWritten`
- **Category:** persistence
- **Status:** COVERED
- **Mutation:** CAUGHT (continuing at another hub failed one; reusing another organisation's half failed one; not noticing a changed file failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-015 — Reconnecting to the hub waits longer after every failure, up to a minute, with a random part, and a revoked certificate stops it

- **Priority:** P1
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClient.kt:418`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClient.kt:400`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClient.kt:378`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClient.kt:432`
- **Preconditions:** —
- **Input:** a hub that refuses, drops or goes silent
- **Expected output / state change:** slower attempts; a connection that stayed up starts from the beginning; a new certificate or "Retry now" tries at once
- **Prohibited:** every device calling at the same moment, or asking for ever with a revoked certificate
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClientRecoveryTest.kt#failedAttemptsBackOffExponentiallyWithinTheJitterBounds`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClientRecoveryTest.kt#aHubThatAcceptsAndImmediatelyDropsIsNotRetriedAtTheMinimumInterval`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClientRecoveryTest.kt#aConnectionThatStaysUpLongEnoughResetsTheBackoff`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClientRecoveryTest.kt#revokedStopsRetryingUntilAnotherCertificateOrRetryNow`, `core/enterprise/src/commonTest/kotlin/com/transfer/flash/core/enterprise/relay/FlashRelayClientRecoveryTest.kt#aSilentHubIsDroppedAfterTheKeepaliveTimeout`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (resetting at once failed one; retrying with a revoked certificate failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### HUBC-R-016 — Leaving works offline: the device forgets at once and tells the hub when it can

- **Priority:** P1
- **Area / module:** hub client / `:core:enterprise`
- **Source of the requirement:** `docs/protocol.md` (organisation hub)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/EnterpriseHub.kt:805`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/EnterpriseHub.kt:806`
- **Preconditions:** —
- **Input:** leaving while the hub cannot be reached
- **Expected output / state change:** credentials and the sealing key go now; the notice is repeated until the hub answers
- **Prohibited:** staying enrolled because the hub is down, or losing the notice in a restart
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubTest.kt#unenrolWhileOfflineClearsLocallyAndRetriesUntilTheHubIsTold`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubTest.kt#unenrolThatCannotClearTheStoreReportsFailureAndKeepsTheDeviceEnrolled`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/EnterpriseHubSealingLifecycleTest.kt#unenrolOfflineStillDeletesTheLocalKey`, `core/enterprise/src/jvmTest/kotlin/com/transfer/flash/core/enterprise/JvmFileEnterpriseTrustStoreAtomicTest.kt#aPendingUnenrolSurvivesARestart`
- **Category:** persistence
- **Status:** COVERED
- **Mutation:** CAUGHT (dropping the notice failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## MTEN — Master server and tenancy

### MTEN-R-001 — Two organisations on one master never see each other's devices, messages or console

- **Priority:** P0
- **Area / module:** tenancy / `:server`, `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN D-5, §7
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/TenantDatabases.kt:62`
- **Preconditions:** two active organisations
- **Input:** traffic and console calls for each
- **Expected output / state change:** each hub answers only its own data; suspending one leaves the other running
- **Prohibited:** a request for one organisation reaching another's database
- **Failure conditions:** none
- **Boundaries:** one organisation suspended
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/e2e/MasterTwoOrganisationsE2eTest.kt#twoOrganisationsOnOneMasterStayApartAndOneCanBeSuspended`
- **Category:** e2e, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-002 — Each tenant owns its database; PUBLIC has no CONNECT; no other tenant role can connect

- **Priority:** P0
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §7.3
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/TenantDatabases.kt:62`, `server/master/src/main/kotlin/com/transfer/flash/server/master/TenantDatabases.kt:120`
- **Preconditions:** a provisioned tenant
- **Input:** connect as another tenant's role; inspect grants
- **Expected output / state change:** refused; the master's role has exactly what it needs; a database left open to every role is named
- **Prohibited:** cross-tenant connections
- **Failure conditions:** a failure names the statement, never the password
- **Boundaries:** a quote in the password stays inside the literal
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/TenantDatabasesTest.kt#aTenantOwnsItsDatabaseAndNoOtherTenantCanConnectToIt`, `server/master/src/test/kotlin/com/transfer/flash/server/master/TenantDatabasesTest.kt#aDatabaseLeftOpenToEveryRoleIsNamedAndATenantsIsNot`, `server/master/src/test/kotlin/com/transfer/flash/server/master/TenantDatabasesTest.kt#aFailureNamesTheStatementButNeverThePassword`, `server/master/src/test/kotlin/com/transfer/flash/server/master/TenantDatabasesTest.kt#theMastersRoleHasExactlyWhatItNeeds`
- **Category:** integration, security
- **Status:** COVERED
- **Note:** needs a real PostgreSQL (embedded in the tests); see TESTING.md
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-003 — The master refuses to start without `master.kek`, or when it is short, long or readable by others; it never replaces one

- **Priority:** P0
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §7.4
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/MasterKek.kt:25`, `server/master/src/main/kotlin/com/transfer/flash/server/master/MasterKek.kt:39`, `server/master/src/main/kotlin/com/transfer/flash/server/master/MasterKek.kt:42`
- **Preconditions:** a data directory
- **Input:** missing, wrong-size, group-readable key; `master-init` over an existing key
- **Expected output / state change:** start refused with a sentence naming the fix; init refuses to replace
- **Prohibited:** a master running with a guessable or shared key
- **Failure conditions:** MasterSetupException
- **Boundaries:** exactly 32 bytes
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterKekTest.kt#theKeyIs32OwnerOnlyBytesAndIsNeverReplaced`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterKekTest.kt#aMissingShortLongOrSharedKeyStopsTheMaster`
- **Category:** unit, security
- **Status:** COVERED
- **Note:** the group-readable case is meaningful only on POSIX; check the test's assumptions in a build session
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-004 — A secret sealed by the master opens only in its own row with its own key

- **Priority:** P0
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §7.4
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/MasterKek.kt:36`
- **Preconditions:** a sealed organisation secret
- **Input:** open it under another row's context or another key
- **Expected output / state change:** refused
- **Prohibited:** a secret moved between rows staying readable
- **Failure conditions:** exception
- **Boundaries:** NIST GCM vector layout
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterKekTest.kt#aSealedSecretOpensOnlyInItsOwnRowWithItsOwnKey`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterKekTest.kt#everyContextNamesItsRow`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterKekTest.kt#theSealedFormIsNonceCiphertextTagAsInTheNistGcmVectors`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-005 — Suspending an organisation stops its hub; resuming starts it; a resume whose hub fails leaves it active and reported

- **Priority:** P1
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §8 (status gates)
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgOperations.kt:57`, `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgOperations.kt:69`
- **Preconditions:** an active organisation
- **Input:** suspend, resume, restart
- **Expected output / state change:** the hub stops and starts; a failed start is reported, not hidden
- **Prohibited:** a suspended organisation still answering devices
- **Failure conditions:** restart reports a failure
- **Boundaries:** a resume whose hub cannot start
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgLifecycleTest.kt#aSuspendedOrganisationsHubStopsAndResumeStartsItAgain`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgLifecycleTest.kt#aResumedOrganisationWhoseHubFailsStaysActive`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgLifecycleTest.kt#restartStopsAndStartsTheHubAndReportsAFailure`
- **Category:** integration, state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-006 — An organisation is listed only when it is active, keyed, allowed by the operator and listed by itself

- **Priority:** P1
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** D-6; MASTER-MULTITENANT-PLAN §10
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgListing.kt:128`
- **Preconditions:** organisations in every combination
- **Input:** list
- **Expected output / state change:** only the active, keyed, double-switched ones appear
- **Prohibited:** listing a suspended or unkeyed organisation
- **Failure conditions:** none
- **Boundaries:** one switch off
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgListingTest.kt#onlyAnActiveKeyedOrganisationWithBothSwitchesOnIsListed`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgLifecycleTest.kt#theOrganisationIsListedOnlyWhenBothSwitchesAreOnAndItIsActive`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-007 — Every listing entry is signed now under the listing key, points at its hub, and binds its logo hash; logo bytes are served only while listed

- **Priority:** P0
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** D-6; §10.7
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgListing.kt:128`
- **Preconditions:** a listed organisation with a logo
- **Input:** list; fetch the logo; unlist; fetch again
- **Expected output / state change:** signed entries; the hash in the entry matches the bytes; not served after unlisting
- **Prohibited:** an unsigned entry; a logo of an unlisted organisation
- **Failure conditions:** none
- **Boundaries:** no logo
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgListingTest.kt#everyEntryIsSignedNowUnderTheListingKeyAndPointsAtItsHub`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgListingTest.kt#aLogosHashIsSignedIntoItsEntryAndItsBytesAreServedOnlyWhileListed`
- **Category:** integration, contract, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-008 — Listing search matches name, slug or description case-insensitively, treats % _ \ ! literally, refuses bad input by name, and pages without repeats

- **Priority:** P1
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** §10
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgListing.kt:128`
- **Preconditions:** 5,000 organisations
- **Input:** searches with wildcards; bad cursors; paging
- **Expected output / state change:** literal matching; each organisation exactly once in order
- **Prohibited:** SQL wildcard injection; skipped or repeated entries
- **Failure conditions:** a named refusal
- **Boundaries:** page boundaries
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgListingTest.kt#searchMatchesNameSlugOrDescriptionCaseInsensitively`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgListingTest.kt#percentUnderscoreBackslashAndBangAreMatchedLiterally`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgListingTest.kt#badInputIsRefusedByName`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgListingTest.kt#pagingOverFiveThousandOrganisationsReturnsEachExactlyOnceInOrder`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-009 — A delegation with fewer than 30 days left is renewed as serial + 1, valid 90 days, same device limit; the serial never repeats

- **Priority:** P0
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §8; DelegationRenewer KDoc
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/DelegationRenewer.kt:29`
- **Preconditions:** organisations with various end dates
- **Input:** the renewal pass
- **Expected output / state change:** renewed only inside 30 days; suspended ones renewed, ones being set up not; a failed write records nothing and the others still renew
- **Prohibited:** a repeated serial; a lapse
- **Failure conditions:** the failure is recorded, nothing half-written
- **Boundaries:** the file ahead of the database
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#aDelegationIsRenewedWhenFewerThan30DaysAreLeftAndNotBefore`, `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#suspendedOrganisationsAreRenewedAndOnesBeingSetUpAreNot`, `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#aFailedWriteRecordsNothingKeepsWhatWasThereAndTheOthersAreStillRenewed`, `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#theSerialNeverRepeatsEvenWhenTheFileIsAheadOfTheDatabase`
- **Category:** unit, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-010 — Changing an organisation's device limit signs a new delegation with the same end; nothing changes while its hub is stopped

- **Priority:** P1
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §8
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/DelegationRenewer.kt:43`
- **Preconditions:** an active organisation
- **Input:** a limit change; a change close to the end; a change while stopped
- **Expected output / state change:** a new serial with the same end; close to the end it also renews; refused while stopped
- **Prohibited:** a limit change that shortens the delegation
- **Failure conditions:** none
- **Boundaries:** close to the end
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#theDeviceLimitIsChangedBySigningANewDelegationWithTheSameEnd`, `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#aLimitChangeCloseToTheEndAlsoRenews`, `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#noLimitChangeWhileTheHubIsStopped`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-011 — Master sign-in: five failures lock the account for 15 minutes; a code works once; sessions end after 30 idle minutes or 12 hours; the CSRF token belongs to its session

- **Priority:** P0
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** D-5; MasterAuth KDoc
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/MasterAuth.kt:119`
- **Preconditions:** an operator account
- **Input:** wrong passwords, a reused code, idle time, a token from another session
- **Expected output / state change:** locked even against the right answer; the second use of a code refused; sessions expire; foreign token refused; a wrong user/password/code all answer the same
- **Prohibited:** credential enumeration; stored plaintext secrets
- **Failure conditions:** Locked / Failed
- **Boundaries:** a sixth sign-in ends the oldest session
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterAuthTest.kt#fiveFailuresLockTheAccountFor15MinutesEvenAgainstTheRightAnswer`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterAuthTest.kt#aCodeWorksOnceOnly`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterAuthTest.kt#aSessionEndsAfter30IdleMinutesOr12HoursAndOnSignOut`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterAuthTest.kt#theCsrfTokenBelongsToItsSession`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterAuthTest.kt#aWrongPasswordCodeOrUserAnswersTheSameAndSaysNothingMore`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterAuthTest.kt#passwordAndCodeTogetherOpenASessionAndNeitherIsStoredInTheClear`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-012 — Only active organisations' hubs start, at most four at a time; a hub that cannot start is degraded alone

- **Priority:** P1
- **Area / module:** tenancy / `:server:master`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §7
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/TenantRuntimeManager.kt:122`
- **Preconditions:** organisations in several states
- **Input:** master start
- **Expected output / state change:** only active ones start; at most 4 in parallel; one failing hub does not stop the others
- **Prohibited:** one bad organisation blocking all
- **Failure conditions:** degraded
- **Boundaries:** exactly four
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/TenantRuntimeManagerTest.kt#onlyActiveOrganisationsStartAndAtMostFourAtATime`, `server/master/src/test/kotlin/com/transfer/flash/server/master/TenantRuntimeManagerTest.kt#aHubThatCannotStartIsDegradedAloneUntilItStarts`
- **Category:** integration, concurrency
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MTEN-R-013 — The public front door never shows the master console or a hub's management paths

- **Priority:** P0
- **Area / module:** tenancy / `:server`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §9
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/TenantRuntimeManager.kt:122`
- **Preconditions:** a master with organisations
- **Input:** requests for `/master/...` and hub admin paths through the public listener
- **Expected output / state change:** not found
- **Prohibited:** exposing the operator console publicly
- **Failure conditions:** 404
- **Boundaries:** a hub's base path
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/e2e/MasterTwoOrganisationsE2eTest.kt#theFrontDoorNeverShowsTheMasterConsoleOrAHubsManagementPaths`
- **Category:** e2e, security
- **Status:** COVERED
- **Note:** the enforcing line cited is the runtime manager; the front-door routing class should be cited precisely in a build session
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

---

## OJR — Organisation join requests

### OJR-R-001 — A join request is refused unless the device key's proof covers every field as sent

- **Priority:** P0
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** MASTER-MULTITENANT-PLAN §11; docs/protocol.md (join requests)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:111`
- **Preconditions:** a device key
- **Input:** a request whose proof signs different fields, or garbage
- **Expected output / state change:** refused, nothing stored
- **Prohibited:** an unsigned request accepted
- **Failure conditions:** Invalid
- **Boundaries:** malformed fields are named
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#aProofThatDoesNotCoverTheFieldsAsSentIsRefused`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#malformedFieldsAreNamed`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-002 — A join request's createdAtMs must be within five minutes of the hub clock, and each new request must be newer than the last (no replay)

- **Priority:** P0
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:108`, `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:123`
- **Preconditions:** a device that asked before
- **Input:** a request 6 min old; the same request again
- **Expected output / state change:** refused; a fresh one keeps the id with a new token
- **Prohibited:** replaying a captured request
- **Failure conditions:** Invalid(createdAtMs)
- **Boundaries:** exactly five minutes
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#createdAtMsMustBeWithinFiveMinutesOfTheHubClock`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#aReplayedRequestIsRefusedAndAFreshOneKeepsTheIdWithANewToken`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-003 — An active member cannot ask to join, and a different key while a request waits is a conflict

- **Priority:** P1
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:118`
- **Preconditions:** an active device; a waiting request
- **Input:** a request from the member; one with another key
- **Expected output / state change:** AlreadyMember; Conflict
- **Prohibited:** a second identity for one device id
- **Failure conditions:** as named
- **Boundaries:** none
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#anActiveMemberCannotAsk`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#aDifferentKeyWhileARequestWaitsIsAConflict`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-004 — At most 500 requests wait at once; the 501st is refused (429 with its sentence) until one leaves

- **Priority:** P1
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:144`, `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:350`
- **Preconditions:** 500 waiting
- **Input:** one more
- **Expected output / state change:** TooManyWaiting / 429
- **Prohibited:** unbounded growth
- **Failure conditions:** 429
- **Boundaries:** exactly 500
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#theFiveHundredAndFirstWaitingRequestIsRefusedUntilOneLeaves`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#aFullWaitingListIsA429WithItsSentence`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-005 — An unknown request id and a wrong poll token get the same answer; the token is compared in constant time

- **Priority:** P0
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11 (the poll token is secret)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:314`
- **Preconditions:** a request
- **Input:** polls with a wrong id or token
- **Expected output / state change:** identical answers
- **Prohibited:** an oracle for valid ids
- **Failure conditions:** not found
- **Boundaries:** none
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#anUnknownIdAndAWrongTokenAnswerTheSame`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#anUnknownIdAndAWrongTokenGetTheSameAnswer`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-006 — An accepted device enrols with its own key; no other key can spend the invite

- **Priority:** P0
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:241`
- **Preconditions:** an accepted request
- **Input:** enrol with the request's key; with another key
- **Expected output / state change:** enrolled; refused
- **Prohibited:** an invite stolen from the poll answer used by another device
- **Failure conditions:** refused
- **Boundaries:** an invite without a binding still takes any key
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#anAcceptedDeviceEnrolsWithItsOwnKeyAndNoOtherKeyCanSpendTheInvite`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#anInviteWithoutABindingStillTakesAnyKey`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#aDeviceWithoutACertificateAsksIsAcceptedAndEnrolsWithTheAnswer`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-007 — Join rate limits: 5 creations per address per hour, 3 per device per day, 120 polls per request per hour

- **Priority:** P1
- **Area / module:** join / `:server:identity`, `:server:foundation`
- **Source of the requirement:** §11
- **Enforced at:** `server/foundation/src/main/kotlin/com/transfer/flash/server/http/RateLimiter.kt:138`, `server/foundation/src/main/kotlin/com/transfer/flash/server/http/RateLimiter.kt:140`, `server/foundation/src/main/kotlin/com/transfer/flash/server/http/RateLimiter.kt:142`
- **Preconditions:** a client
- **Input:** bursts above each limit
- **Expected output / state change:** 429 with Retry-After
- **Prohibited:** abuse of the public endpoint
- **Failure conditions:** 429
- **Boundaries:** exactly the limit
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#creationIsLimitedToFivePerAddressPerHour`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#creationIsLimitedToThreePerDevicePerDay`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#pollingIsLimitedTo120PerRequestPerHour`
- **Category:** integration, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-008 — A waiting request expires after 14 days and can no longer be decided; an accepted one expires after 7 days and the sweep revokes its invite

- **Priority:** P1
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:351`, `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:352`
- **Preconditions:** a request
- **Input:** time passes
- **Expected output / state change:** expired; accept or reject refused
- **Prohibited:** a decision on an expired request
- **Failure conditions:** decision refused
- **Boundaries:** exactly 14 days
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#aWaitingRequestExpiresAndCanNoLongerBeDecided`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#anAcceptedRequestThatIsNeverUsedExpiresAndItsInviteIsRevoked`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#anExpiredRequestThatWasNeverSweptDoesNotBlockANewOne`
- **Category:** unit, state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-009 — A rejection reaches the applicant with its reason, cleaned to one line

- **Priority:** P1
- **Area / module:** join / `:server:identity`, `:server:foundation`
- **Source of the requirement:** §11
- **Enforced at:** `server/foundation/src/main/kotlin/com/transfer/flash/server/text/OneLineText.kt:17`, `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:266`
- **Preconditions:** a waiting request
- **Input:** reject with a multi-line reason
- **Expected output / state change:** the poll shows `rejected` and the one-line reason; the device may ask again
- **Prohibited:** line breaks or control characters reaching the app
- **Failure conditions:** none
- **Boundaries:** the limit counts code points after cleaning
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#aRejectionReachesTheApplicantWithItsReason`, `server/foundation/src/test/kotlin/com/transfer/flash/server/text/OneLineTextTest.kt#theLimitIsInclusiveAndCountsCodePointsAfterCleaning`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-010 — Accepting and cancelling at the same time leave exactly one winner

- **Priority:** P0
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:241`
- **Preconditions:** a waiting request
- **Input:** accept and cancel racing
- **Expected output / state change:** exactly one succeeds; the state is consistent
- **Prohibited:** an accepted request that was also cancelled
- **Failure conditions:** the loser is refused
- **Boundaries:** none
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#acceptAndCancelRacingLeaveExactlyOneWinner`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-011 — Join routes exist only on master-run hubs, refuse a call carrying an Authorization header, and the listing switch gates only new requests

- **Priority:** P0
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRoutes.kt:52`
- **Preconditions:** a standalone hub; a master-run hub
- **Input:** calls to the join routes
- **Expected output / state change:** 404 on a standalone hub; refused with a bearer; polls still work after unlisting
- **Prohibited:** credentials sent to an unauthenticated route
- **Failure conditions:** refusal
- **Boundaries:** the gate opens only the join routes
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#aStandaloneHubHasNoJoinRoutes`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#aCallThatCarriesAnAuthorizationHeaderIsRefused`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#theListingGatesOnlyNewRequests`, `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#theGateOpensOnlyTheJoinRoutesThemselves`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-012 — Accepting a request refuses whatever a console invite would refuse (delegation scope, device limit)

- **Priority:** P0
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** §11
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:241`
- **Preconditions:** a delegation without the needed scope
- **Input:** accept
- **Expected output / state change:** refused with the same reason as the console
- **Prohibited:** accepting beyond the organisation's delegation
- **Failure conditions:** refusal
- **Boundaries:** device limit reached
- **Tests:** `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#acceptingRefusesWhatAConsoleInviteWouldRefuse`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#aHubWithoutItsDataKeyCannotRunJoinRequests`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### OJR-R-013 — Each documented refusal answers its documented status and sentence

- **Priority:** P1
- **Area / module:** join / `:server:identity`
- **Source of the requirement:** docs/protocol.md (join requests)
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRoutes.kt:65`
- **Preconditions:** a master-run hub
- **Input:** each refusal case
- **Expected output / state change:** the documented status and sentence
- **Prohibited:** an undocumented answer
- **Failure conditions:** as documented
- **Boundaries:** none
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#theAnswersForEachRefusalAreTheDocumentedOnes`
- **Category:** contract
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

---

## LOGO — Logo processing

### LOGO-R-001 — A logo upload over 1 MiB is refused whatever it holds

- **Priority:** P1
- **Area / module:** logo / `:server:admin`
- **Source of the requirement:** §10.7
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/LogoImage.kt:52`
- **Preconditions:** none
- **Input:** an upload of 1 MiB + 1
- **Expected output / state change:** Refused(TOO_BIG)
- **Prohibited:** decoding a huge upload
- **Failure conditions:** refusal
- **Boundaries:** exactly 1 MiB
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#anUploadOverOneMebibyteIsRefusedWhateverItHolds`
- **Category:** unit, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### LOGO-R-002 — Only PNG and JPEG magic bytes are accepted; a broken file with the right magic is unreadable

- **Priority:** P1
- **Area / module:** logo / `:server:admin`
- **Source of the requirement:** §10.7
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/LogoImage.kt:116`
- **Preconditions:** none
- **Input:** GIF, WebP, SVG, a truncated PNG
- **Expected output / state change:** refused or unreadable
- **Prohibited:** decoding untrusted formats
- **Failure conditions:** refusal
- **Boundaries:** none
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#onlyPngAndJpegMagicBytesAreAccepted`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#aBrokenFileWithTheRightMagicIsUnreadable`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### LOGO-R-003 — A side over 4096 pixels is refused (exactly 4096 is not), and a decompression bomb is refused from its header before any pixel is decoded

- **Priority:** P0
- **Area / module:** logo / `:server:admin`
- **Source of the requirement:** §10.7
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/LogoImage.kt:73`
- **Preconditions:** none
- **Input:** 4097 px; 4096 px; a tiny file declaring 60000 × 60000
- **Expected output / state change:** refused; accepted; refused before decoding
- **Prohibited:** memory exhaustion from a crafted header
- **Failure conditions:** Refused(TOO_LARGE_PIXELS)
- **Boundaries:** exactly 4096
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#aSideOver4096PixelsIsRefusedAndExactly4096IsNot`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#aDecompressionBombIsRefusedFromItsHeaderBeforeAnyPixelIsDecoded`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### LOGO-R-004 — Every logo is redrawn as a 256 × 256 PNG (centre-cropped), deterministically, with no metadata such as EXIF location

- **Priority:** P0
- **Area / module:** logo / `:server:admin`
- **Source of the requirement:** §10.7; LOGO-02
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/LogoImage.kt:24`
- **Preconditions:** none
- **Input:** PNG, JPEG with GPS EXIF, transparent PNG, a wide image
- **Expected output / state change:** a 256 × 256 PNG; the same upload gives the same bytes and hash; no EXIF
- **Prohibited:** publishing a member's location
- **Failure conditions:** none
- **Boundaries:** transparency kept
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#aPngAJpegAndATransparentPngAreAllRedrawnAt256Square`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#aWideImageIsCroppedToItsCentredSquare`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#theSameUploadAlwaysGivesTheSameBytesAndHash`, `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#exifWithALocationInAJpegIsGoneFromTheStoredLogo`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

---

## GRP — Groups, roster, membership, secrets

### GRP-R-001 — A v2 group charter is valid only from a paired, pinned owner (or one admitted by an accepted invite), with the id derived from the owner key and the v2 prefix

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-044; GM-4
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRules.kt:24`
- **Preconditions:** a received charter
- **Input:** charters from unpaired owners, with a wrong id derivation, tampered, signed by another key, for a legacy id
- **Expected output / state change:** only the honest charter is accepted
- **Prohibited:** a member squatting the owner's group id
- **Failure conditions:** a reason string (rejected)
- **Boundaries:** an invite with a tampered signature
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aCharterFromAPairedPinnedOwnerIsValid`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aCharterWhoseOwnerIsNotPairedIsRejected`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aCharterFromAnUnpairedOwnerWithAcceptedInviteIsValid`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aCharterWithInviteButWrongIdDerivationIsRejected`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aMemberCannotSquatTheOwnersGroupId`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aTamperedCharterFailsItsSignature`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#theGroupIdMatchesTheIndependentlyComputedVector`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-002 — Membership certs: only the owner and admins issue them; an admin cannot make or remove another admin or the owner; a member cannot add, promote or reactivate itself

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-044; GM-9 (membersMayAdd)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRules.kt:52`
- **Preconditions:** a signed roster
- **Input:** certs from members, admins and the owner in every role combination
- **Expected output / state change:** only authorised issuance and removal are accepted
- **Prohibited:** privilege escalation inside a group
- **Failure conditions:** a reason string (rejected)
- **Boundaries:** a member allowed to add (membersMayAdd) still cannot demote an admin or replace a known key
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aMemberCannotAddAnyoneOrPromoteThemselves`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#anAdminCannotIssueAnotherAdminCert`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#anAdminCannotRemoveOwnerOrAdmin`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#r13AnAdminCannotDemoteAnotherAdminToMember`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aMemberCannotReactivateThemselvesWithASelfSignedCert`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#f2AMemberWhoMayAddCannotDemoteAnAdmin`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#f2AMemberWhoMayAddCannotReplaceTheKeyOfAKnownMember`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#anUnauthorizedIssuerIsRejected`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-003 — A member's own leave is believed only when signed by a key known for that member; no one signs another member's leave

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-044
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRules.kt:52`
- **Preconditions:** a roster
- **Input:** leave tombstones signed by the member, by another member, by the owner
- **Expected output / state change:** the member's own and the owner's are accepted; another member's is refused
- **Prohibited:** forging a member out of a group
- **Failure conditions:** rejected
- **Boundaries:** the owner leaving
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aMembersOwnLeaveIsBelievedOnlyWhenSignedByAKeyWeKnowForThem`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aMemberCannotSignAnotherMembersLeave`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#anOwnerMayLeaveAndTheTombstoneVerifiesWithTheOwnerKey`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-004 — Every signed group message binds all its fields and its group; it verifies only with its author's key

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-044
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRules.kt:206`
- **Preconditions:** a v2 group
- **Input:** a message with a changed field, another key, or replayed into another group
- **Expected output / state change:** refused
- **Prohibited:** impersonating a member; cross-group replay
- **Failure conditions:** false
- **Boundaries:** every field
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#everySignedMessageFieldIsBoundToTheSignature`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aMessageDoesNotVerifyWithSomeoneElsesKeyOrABrokenSignature`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aSignedMessageCannotBeReplayedIntoAnotherGroup`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRulesTest.kt#aCertOfAnotherGroupCannotBeReplayedHere`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-005 — In a v2 group an unsigned or altered message from a member is dropped and not acknowledged; a relay may forward but not speak for another author

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-044
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRules.kt:206`
- **Preconditions:** a v2 group with three devices
- **Input:** an unsigned message; text changed after signing; a relay re-signing as itself while naming another author
- **Expected output / state change:** dropped, no ack; an honest relay is kept
- **Prohibited:** a member speaking for another
- **Failure conditions:** dropped
- **Boundaries:** attachments carry the signature too
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#an unsigned message from an active member of a v2 group is dropped and not acknowledged`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a message whose text changed after signing is dropped`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a member cannot speak for another member`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a relay that names another author but signed the message itself is dropped, an honest relay is kept`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#sendGroupAttachment signs message and beginGroupAttachment propagates signature over wire in v2 group`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a signed message with several lines arrives whole on every device`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** CAUGHT (leaving the lines of a signed message escaped failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### GRP-R-006 — Group creation refuses an invitee that is offline or presents a key its pin does not vouch for, instead of silently making a legacy group

- **Priority:** P1
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-064 (ERROR-095)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:3096`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:3075`
- **Preconditions:** capable invitees
- **Input:** create with an offline invitee; a key mismatch; an invitee speaking only level 1
- **Expected output / state change:** refused by name; a level-1 invitee makes the whole group legacy (which still works)
- **Prohibited:** a silent downgrade to legacy
- **Failure conditions:** create fails
- **Boundaries:** a legacy and a v2 group coexist
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a group is not created as legacy for an invitee that is simply not connected`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#create fails instead of falling back to legacy when a capable invitee has no session key`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#create fails when the key a device presented is not the key its pin vouches for`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#an invitee that only speaks level 1 makes the whole group legacy and legacy still works`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-007 — A removed or departed member cannot send; its screen says so, it loses call actions, and nothing it types is stored or sent

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-044 V2 (removal ripple)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:7009`
- **Preconditions:** a member removed by the owner, or one that left
- **Input:** sendText
- **Expected output / state change:** selfMembership Removed/Left; no stored row; no outbound frame; no call buttons
- **Prohibited:** a removed member's message reaching the group
- **Failure conditions:** nothing stored
- **Boundaries:** a member who left by choice gets no removal notice
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a removed member cannot send, its screen says so and it is out of the calls`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a member who leaves sees the group as left and cannot send`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a member who left by choice is not sent a removal notice`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-008 — Removing a member rotates the group secret with the tombstone; the removed device's request for the new secret is refused; a crash between them is recovered at start

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** GM-6, GINV-4
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/SignedGroups.kt:690`
- **Preconditions:** a group with a removed member
- **Input:** removal; the removed device asks for the secret; a crash after the tombstone
- **Expected output / state change:** new epoch for the others only; refused for the removed device; recovery rotates on start
- **Prohibited:** a removed device holding the new secret
- **Failure conditions:** refused
- **Boundaries:** an offline member gets the secret from a non-admin member
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupRotationTest.kt#remove then rotate then offline member gets secret from non-admin member`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupRotationTest.kt#removed device asks for secret and is refused`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupRotationTest.kt#crash between tombstone and rotation is recovered on start`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupRotationTest.kt#secret not matching commit is refused`
- **Category:** integration, security, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-009 — Concurrent rotations converge: the smaller rotationId wins and the loser re-rotates on top

- **Priority:** P0
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** GM-6
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/SignedGroups.kt:595`
- **Preconditions:** two admins
- **Input:** both rotate at once
- **Expected output / state change:** every device converges on one epoch with both removals
- **Prohibited:** a split group with two secrets
- **Failure conditions:** none
- **Boundaries:** equal epochs
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupRotationTest.kt#two admins rotate concurrently and both converge`
- **Category:** concurrency, state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-010 — After a rotation an old invite is refused and gives no notice; a manual rotation changes the group code and keeps every member

- **Priority:** P1
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** GM-6; ADR-076
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/SignedGroups.kt:690`
- **Preconditions:** a rotated group
- **Input:** an old invite link; a manual rotation
- **Expected output / state change:** old invite refused silently; members intact
- **Prohibited:** an old link admitting someone after a rotation
- **Failure conditions:** refused
- **Boundaries:** manual reason
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupRotationTest.kt#old invite after rotation is refused and gives no notice`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupRotationTest.kt#admin manual rotation changes group code and keeps members intact`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-011 — Signed group settings: the highest valid version wins, a tie goes to the smaller opId, forged updates are refused, and concurrent updates are not lost

- **Priority:** P1
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-074 (GM-9)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSettings.kt:82`
- **Preconditions:** a v2 group
- **Input:** competing settings bundles; a forged one; concurrent local edits
- **Expected output / state change:** deterministic winner; forged refused; no lost update
- **Prohibited:** two devices disagreeing for good
- **Failure conditions:** rejected
- **Boundaries:** equal version and opId
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testSettingsVersionOrdering`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testTieBreakingOnEqualVersion`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testForgedUpdateRejection`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testConcurrentSettingsUpdatesAreNotLost`
- **Category:** unit, concurrency, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-012 — Group settings are enforced: file serving obeys swarmServing and the device's preference, invite sharing obeys inviteSharers, adding obeys membersMayAdd, and maxMembers caps the roster

- **Priority:** P1
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-074
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGate.kt:45`
- **Preconditions:** a group with restrictive settings
- **Input:** a file request; an invite share; an add; one member too many
- **Expected output / state change:** each refused per the setting
- **Prohibited:** settings that are only advisory
- **Failure conditions:** refused
- **Boundaries:** exactly maxMembers
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testGateRestrictionOnFileServe`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testInviteSharersRestriction`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testMembersMayAddRestriction`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#testMaxMembersEnforced`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-013 — Group size limits: legacy groups hold at most 6, v2 groups at most 20, and a 20-member mesh fits the session ceiling with headroom

- **Priority:** P1
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-044 V2; ADR-057
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupPolicy.kt:90`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupPolicy.kt:69`
- **Preconditions:** none
- **Input:** the constants and the dial budget
- **Expected output / state change:** 6 and 20; 19 peers ≤ the dial budget
- **Prohibited:** raising a limit without the session budget
- **Failure conditions:** none
- **Boundaries:** 20
- **Tests:** `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/group/GroupSizeBudgetTest.kt#the number the plan states is the number the code has`, `core/engine/src/commonTest/kotlin/com/transfer/flash/core/engine/group/GroupSizeBudgetTest.kt#every other member of a full group fits the dial budget`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodecTest.kt#policyRequiresLocalMemberAndSixDeviceMaximum`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupPolicyMemberLimitTest.kt#a v2 roster of exactly 20 is valid and 21 is not`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupPolicyMemberLimitTest.kt#a roster with a duplicate, a blank id, or without this device is invalid at any size`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (`members.size in minMembers..(maxMembers + 1)` in `GroupPolicy.kt:100` failed 1/3 in `GroupPolicyMemberLimitTest`)
- **Last verified:** 2026-12-13, PASS (`:core:messaging:jvmTest` 477/0/0; `:core:messaging:testAndroidHostTest` 766/0/0)

### GRP-R-014 — A group's history ceiling is signed by the owner, cannot be moved onto another settings object, and older builds still apply every other setting

- **Priority:** P1
- **Area / module:** groups / `:core:messaging`
- **Source of the requirement:** ADR-105
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSettings.kt:82`
- **Preconditions:** a v2 group
- **Input:** a tampered ceiling; a ceiling signature moved; an old build; a member changing it
- **Expected output / state change:** tampered refused and the genuine applied; old builds keep other settings
- **Prohibited:** a member widening history access
- **Failure conditions:** refused
- **Boundaries:** the default ceiling stays off the wire
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#theHistoryCeilingIsSignedByTheOwnerAndReachesMembers`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#aTamperedCeilingIsRefusedAndTheGenuineOneIsApplied`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#aCeilingSignatureCannotBeMovedOntoAnotherSettingsObject`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#aPlainMemberCannotChangeTheCeilingAndAnUnknownNameIsRefused`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupSettingsTest.kt#anOlderBuildThatDoesNotKnowTheCeilingStillAppliesEveryOtherSettingOfTheSameObject`
- **Category:** unit, security, contract
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### GRP-R-015 — A group secret never appears in toString

- **Priority:** P0
- **Area / module:** groups / `:core:security`
- **Source of the requirement:** GM-1; AGENTS.md §24
- **Enforced at:** `core/security/src/commonMain/kotlin/com/transfer/flash/core/security/group/GroupSecret.kt:49`
- **Preconditions:** a secret
- **Input:** toString of the secret and of an invite holding it
- **Expected output / state change:** `GroupSecret(redacted)`
- **Prohibited:** a group secret in a log
- **Failure conditions:** none
- **Boundaries:** none
- **Tests:** `core/security/src/commonTest/kotlin/com/transfer/flash/core/security/group/GroupSecretTest.kt#toStringNeverExposesSecretBytes`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)
### GRP-R-016 — A member that has nothing yet is answered from the start, whatever version it runs

- **Priority:** P0
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** ADR-100; `docs/protocol.md` (history window, paging and the watermark)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodec.kt:129`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodec.kt:419`
- **Preconditions:** —
- **Input:** the first request of a member without messages; the same from an older build, whose id is blank
- **Expected output / state change:** the member asked answers with its older messages
- **Prohibited:** dropping the request without a word
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodecTest.kt#aRequestFromTheStartNeverCarriesABlankIdAndIsReadFromEveryBuild`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#the owner adds a member later and the newcomer gets the roster and only signed history`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#history a member signed before leaving still reaches a newcomer`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#aWindowedRequestIsAnsweredInPagesThatContinueToTheEndAndMoveTheWatermark`
- **Category:** integration, contract
- **Status:** COVERED
- **Mutation:** CAUGHT (sending the blank id again failed one; refusing the blank id again failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### GRP-R-017 — A member serves older messages only inside the group's signed limit, whatever is asked

- **Priority:** P0
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** ADR-100; `docs/protocol.md` (history window, paging and the watermark)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicy.kt:100`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicy.kt:105`
- **Preconditions:** —
- **Input:** a request for everything in a group that allows a day, or nothing; a request without files
- **Expected output / state change:** only what the limit allows; no file offers when they were not asked for
- **Prohibited:** a new member reading what the owner did not allow
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#aHolderServesOnlyInsideItsCeilingWhateverTheRequesterAsks`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#aNoneCeilingServesNothingEvenToAnOlderRequester`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#noFilesWhenTheMemberDidNotAskForThem`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicyTest.kt#aHolderServesTheSmallerOfTheRequestAndTheCeiling`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicyTest.kt#anOlderRequesterWithNoWindowGetsTodaysWindowsButStillTheCeiling`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicyTest.kt#filesNeverReachBackFurtherThanSevenDaysWhateverTheCeiling`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (serving past the limit failed two; offering files anyway failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### GRP-R-018 — A new member asks for nothing before the person has chosen how much history to get

- **Priority:** P1
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** ADR-100; `docs/protocol.md` (history window, paging and the watermark)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicy.kt:150`
- **Preconditions:** —
- **Input:** a member whose history card is still open
- **Expected output / state change:** no request; after the choice, one inside the group's limit
- **Prohibited:** loading history nobody asked for
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#aNewMemberAsksNothingUntilItChoosesAndTheChoiceIsClampedToTheCeiling`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#skippingHistoryStoresASkippedStateAndAsksForNoFiles`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicyTest.kt#aMemberThatHasNotChosenYetAsksForNothing`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicyTest.kt#aMemberWhoChoseNoHistoryNeverReachesBeforeItsJoin`
- **Category:** privacy, state-machine
- **Status:** COVERED
- **Mutation:** CAUGHT (asking at once failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### GRP-R-019 — No older message is skipped: the mark moves only after a whole page and never past what arrived

- **Priority:** P0
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** ADR-100; `docs/protocol.md` (history window, paging and the watermark)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicy.kt:196`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicy.kt:197`
- **Preconditions:** —
- **Input:** a page that lost a message; a marker that claims more than was sent; an older page that ends late
- **Expected output / state change:** the next session asks again from the last whole page
- **Prohibited:** a gap nobody asks for again
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#aPageThatLostAFrameLeavesTheWatermarkAndTheNextSessionRecoversTheGap`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#g12AMarkerCannotMoveTheWatermarkPastTheRowsItActuallySent`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#s1TheOldRequestSkipsARowMissedBelowTheNewestOneAndTheWatermarkedRequestDoesNot`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicyTest.kt#theWatermarkMovesOnlyWhenTheWholePageWasReceived`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupHistoryPolicyTest.kt#theWatermarkNeverMovesBackwardsAndAnEmptyPageLeavesItAlone`
- **Category:** integration, property
- **Status:** COVERED
- **Mutation:** CAUGHT (counting a page with a gap failed one; moving the mark back failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### GRP-R-020 — One member at a time sends the older messages; one that goes quiet is replaced

- **Priority:** P1
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** ADR-100 (G3)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/CatchUpLane.kt:54`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/CatchUpLane.kt:81`
- **Preconditions:** —
- **Input:** a group of twenty where nineteen could answer; one that never does
- **Expected output / state change:** each message comes from one member; after the waiting time the next one is asked
- **Prohibited:** nineteen copies of every message, or waiting for ever
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#g3ANewMemberOfATwentyMemberGroupGetsEachRowFromOneHolderNotNineteen`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#g3AHolderThatNeverAnswersIsReplacedAfterTheStallTime`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#g3AHolderWithoutASessionIsSkippedAndTheNextOneIsAsked`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/CatchUpLaneTest.kt#onlyTheFirstOfManyHoldersIsStartedAndTheRestWait`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/CatchUpLaneTest.kt#aCompleteChainThatDeliveredRowsEndsTheEpisodeAndTheOthersAreNeverAsked`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/CatchUpLaneTest.kt#aHolderThatDeliveredNothingHandsOverToTheNextOne`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/CatchUpLaneTest.kt#aHolderThatGoesQuietIsReplacedAfterTheStallTime`
- **Category:** state-machine
- **Status:** COVERED
- **Mutation:** CAUGHT (believing an empty answer failed one; waiting for ever failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### GRP-R-021 — Older messages are accepted only from the member that was asked, for that group and in time

- **Priority:** P0
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** ADR-044 V1a (F-4)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/OutgoingSyncRequest.kt:29`
- **Preconditions:** —
- **Input:** history nobody asked for; from another member; for another group; long after the request
- **Expected output / state change:** dropped
- **Prohibited:** a member filling a chat with invented history
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/OutgoingSyncRequestTest.kt#accepts a push from the asked peer for the asked group inside the ttl`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/OutgoingSyncRequestTest.kt#rejects another peer, another group and an expired round`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a relay that names another author but signed the message itself is dropped, an honest relay is kept`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (accepting anybody's history failed one; accepting another group's failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### GRP-R-022 — A member that asks again and again is answered only up to a budget

- **Priority:** P2
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** ADR-100 (G11)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:6332`
- **Preconditions:** —
- **Input:** requests back to back from one member
- **Expected output / state change:** answers stop until the next window
- **Prohibited:** one member keeping the others' phones busy
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#g11ARequesterThatHammersAHolderIsAnsweredOnlyUpToTheBudget`
- **Category:** resilience
- **Status:** COVERED
- **Mutation:** CAUGHT (a budget per request failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

### GRP-R-023 — Every list in a group message is read up to the most this app writes, and not further

- **Priority:** P1
- **Area / module:** groups, older messages / `:core:messaging`
- **Source of the requirement:** `ERROR-1185`
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodec.kt:778`
- **Preconditions:** —
- **Input:** six first members, five added, a hundred message ids, twenty names; one more of each
- **Expected output / state change:** read; one more is refused
- **Prohibited:** an honest message that no device can read; a list without a limit
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodecTest.kt#aListIsReadUpToWhatThisAppWritesAndNotFurther`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/GroupHistorySyncTest.kt#aWindowedRequestIsAnsweredInPagesThatContinueToTheEndAndMoveTheWatermark`
- **Category:** contract, boundary
- **Status:** COVERED
- **Mutation:** CAUGHT (one limit of five again failed two; one more than the limit failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

---

## MSG — Chat repository, outbox, receipts, read state

### MSG-R-001 — A failed outbox delivery backs off (1 s doubling, capped at 60 s), keeps retrying a young message, gives up only when the wall-clock budget expires, and flushes at once when the peer's session comes up

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-059
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:7721`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:8855`
- **Preconditions:** a queued message to an unreachable peer
- **Input:** repeated failures; time passing; a session-up event
- **Expected output / state change:** growing gaps up to 60 s; Failed only after the budget; an immediate flush on session up
- **Prohibited:** retrying every tick; failing a young message after many quick tries
- **Failure conditions:** Failed with the visible state
- **Boundaries:** the budget boundary
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#failed outbox delivery backs off instead of retrying every tick`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#outbox keeps retrying a young message that has failed many times`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#outbox delivery gives up once the wall-clock budget expires and marks the message failed`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#notifyPeerSessionUp flushes a queued outbox message stuck in backoff`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#a message left from before a restart goes out on the first pass`
- **Category:** unit, state-machine, resilience
- **Status:** COVERED
- **Mutation:** CAUGHT (the order from before `ERROR-1190` failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### MSG-R-002 — A message's status never moves backwards: a delivery receipt or radio ack after READ leaves it READ; a delivery receipt still lifts a Failed row to Delivered

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`, `:core:persistence`
- **Source of the requirement:** F34 (2026-10-22 review)
- **Enforced at:** `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/MessageDao.kt:179`, `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/MessageDao.kt:191`
- **Preconditions:** an outbound message
- **Input:** receipts arriving out of order
- **Expected output / state change:** READ is final; Failed → Delivered allowed
- **Prohibited:** READ shown as Delivered
- **Failure conditions:** none
- **Boundaries:** radio acknowledgement after read
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#a delivery receipt arriving after a read receipt leaves the row READ`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#a radio acknowledgement arriving after a read receipt leaves the row READ`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#a delivery receipt still turns a failed row into delivered`
- **Category:** integration, state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-003 — Sending, receiving or a group state frame never resets a chat's read cursor, pin, mute or archive; a new message moves the chat to the top

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-062 (ERROR-087)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:2288`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:6929`
- **Preconditions:** a pinned, muted chat with a read cursor
- **Input:** send, receive, a legacy group state frame
- **Expected output / state change:** cursor, pin, mute kept; the chat moves up; an unknown chat is created
- **Prohibited:** a chat showing unread after it was read; losing a pin
- **Failure conditions:** none
- **Boundaries:** a chat with no row yet
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#sending a text keeps the read cursor pin and mute of the chat`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#an inbound text keeps the chat pinned and muted and still moves it to the top`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#a legacy group state frame keeps the groups pin mute archive and read cursor`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#a closed chat keeps its read cursor when a new message arrives`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#an inbound text for a chat this device has no row for yet creates it`
- **Category:** integration, regression(ERROR-087)
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-004 — An open chat follows its newest message with the read cursor; closing or switching chats acknowledges what was shown

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-062 (ERROR-087)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:1959`
- **Preconditions:** an open chat
- **Input:** new messages; close; open another chat
- **Expected output / state change:** read and acknowledged to the sender; a closed idle chat writes nothing
- **Prohibited:** a shown message left unread
- **Failure conditions:** none
- **Boundaries:** close right after a message was shown
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#an open chat follows its newest message with the read cursor`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#closing a chat right after a message was shown still marks it read and tells the sender`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#opening another chat straight after the first acknowledges the first`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/ConversationReadStateTest.kt#a chat that is closed and has nothing outstanding writes nothing on close`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-005 — Direct text path order: LAN, then the hub only when it reports the peer online, then the radio, then the hub mailbox last

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-229 (ADR-122)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:8895`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:8987`
- **Preconditions:** a peer reachable in different ways
- **Input:** a send
- **Expected output / state change:** the first live path carries it; the probe names it; a colleague the radio cannot reach still gets the mailbox
- **Prohibited:** a mailbox deposit treated as a delivery while a live path exists
- **Failure conditions:** the next path is tried
- **Boundaries:** a radio carry with no ack is also deposited on retry
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#ADR229 without a LAN session the radio carries the text when the hub cannot deliver now`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#ADR229 a colleague the radio cannot reach still gets the mailbox`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#HUBC when the LAN delivers and the receipt comes the hub is never used`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#HUBC when the LAN write gets no receipt within the grace the hub also gets the message`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-006 — A chat whose radio policy is Never never transmits by radio; a paired radio whose link is down is not a live path

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-354 (RADIO-PATH-01)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:2423`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:8949`
- **Preconditions:** a radio pairing key
- **Input:** send with policy Never; send with the link down
- **Expected output / state change:** no radio transmission; the link-down radio is skipped
- **Prohibited:** transmitting against the user's per-chat choice
- **Failure conditions:** next path or queued
- **Boundaries:** policy persisted per direct chat only
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#RADIO-PATH-01 a chat set to Never never transmits even when the radio is ready`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#RADIO-PATH-01 a paired radio with the link down is not treated as a live path`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#radio fallback policy is persisted per direct conversation only`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-007 — The same message delivered twice (for example by LAN and hub) is stored once

- **Priority:** P0
- **Area / module:** messaging / `:core:messaging`, `:core:persistence`
- **Source of the requirement:** ADR-122 (dedup by message id)
- **Enforced at:** `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/MessageDao.kt:20`
- **Preconditions:** a received message
- **Input:** the same id again over the hub
- **Expected output / state change:** one stored row; one notification
- **Prohibited:** duplicate messages
- **Failure conditions:** none
- **Boundaries:** LAN then hub
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#HUBC the same hub delivery twice stores one message`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-008 — Group traffic from an untrusted, non-member, inactive or spoofed sender is dropped without a notification (messages, state frames, typing, deletes)

- **Priority:** P0
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** GM-5 (group gate); ADR-044
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGate.kt:28`
- **Preconditions:** a group
- **Input:** frames from strangers, removed members, or naming another author
- **Expected output / state change:** dropped silently
- **Prohibited:** a stranger writing into a group
- **Failure conditions:** dropped
- **Boundaries:** an active trusted member is accepted
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#untrusted or non-member group message is dropped without notification`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#state frame from an untrusted transport peer is dropped`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#group typing accepts trusted active member and drops inactive untrusted and spoofed senders`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#group delete fans out trusted active members and receiver drops spoof untrusted nonmember`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#an active member that is paired may exchange everything`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#a member this device never paired with is heard only in a signed group that vouches for its session key`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#a stranger or a former member is refused even when it is a paired device`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#after this device left the group nobody exchanges its traffic here`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#switching sharing off stops only serving files`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#this device is a member of a signed group through its own key although nobody pairs with themselves`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#membership without a session needs an active row and a key or a pairing`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/group/RosterGroupGateTest.kt#a change is announced with the group it is about`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** CAUGHT (ignoring the pairing failed two; hearing a former member failed one; ignoring that this device left failed one; serving with sharing off failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### MSG-R-009 — Only a message's author can delete it for everyone; the delete clears reply previews and leaves a tombstone

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** UI-020 (delete for everyone)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:2305`, `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:8244`
- **Preconditions:** a conversation
- **Input:** delete for everyone by the author and by someone else
- **Expected output / state change:** the author's delete propagates and leaves a tombstone; replies lose their preview; another sender's request is ignored
- **Prohibited:** deleting another person's message
- **Failure conditions:** no action
- **Boundaries:** group delete from a non-member
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#delete for everyone sends direct action only for the local author`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#delete for everyone clears reply previews and inserts tombstone`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-010 — A group send fans out per member and its outbox row retires only at full quorum; a member removed after the send is not written to again

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-059
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:3075`
- **Preconditions:** a group of several members
- **Input:** a send; receipts arriving; a removal mid-way
- **Expected output / state change:** the row retires when every current member has it; the removed member is dropped from the quorum
- **Prohibited:** a stuck outbox row because of a removed member
- **Failure conditions:** none
- **Boundaries:** a receipt naming a message with no delivery rows changes nothing
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#group send fans out per member and full quorum retires the outbox`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#a group receipt that names a message with no delivery rows changes nothing`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#a member removed after the send is not written to again and does not hold the row open`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-011 — A text sent from a notification reply waits for the message and outbox rows to commit before reporting success

- **Priority:** P0
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-369 (inline reply)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:3849`
- **Preconditions:** a real database
- **Input:** an inline reply for a direct chat and a group
- **Expected output / state change:** success only after commit; nothing lost if the process dies right after
- **Prohibited:** a reply lost because the process was killed
- **Failure conditions:** false when the write fails
- **Boundaries:** group and direct
- **Tests:** `core/messaging/src/jvmTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryRestartRealDbTest.kt#direct text from a notification waits for the message and outbox transaction to commit`, `core/messaging/src/jvmTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryRestartRealDbTest.kt#group text from a notification waits for the message and outbox transaction to commit`
- **Category:** integration, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-012 — History paging loads beyond 100 rows, deduplicates in-flight requests, and stops at exhaustion

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** P1 Wave 1 (loadMoreHistory)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:2490`
- **Preconditions:** a chat with more than 100 messages
- **Input:** repeated loadMoreHistory calls, some concurrent
- **Expected output / state change:** each page once; no duplicates; stops at the oldest
- **Prohibited:** duplicate rows; endless loading
- **Failure conditions:** none
- **Boundaries:** exactly 100
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryPagingAndIdentityTest.kt#loadMoreHistory paginates beyond 100 rows, deduplicates in-flight, and stops at exhaustion`
- **Category:** integration, concurrency
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-013 — A relayed bundle never admits a device to a group whose owner it has not paired with, and such a device is told why once

- **Priority:** P0
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-044
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupSignatureRules.kt:24`
- **Preconditions:** a v2 group
- **Input:** a roster bundle relayed by a member to a device unpaired with the owner
- **Expected output / state change:** not admitted; one explanatory notice
- **Prohibited:** admission by relay
- **Failure conditions:** not admitted
- **Boundaries:** repeated bundles give one notice
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a relayed bundle does not admit a device to a group whose owner it has not paired with`, `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/SignedGroupsTest.kt#a device added to a group whose owner it has not paired with is told why, once`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-014 — A delivery receipt for a hub message returns through the hub when there is no LAN session

- **Priority:** P1
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-122
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepository.kt:8895`
- **Preconditions:** a message received through the hub
- **Input:** the receipt
- **Expected output / state change:** sent through the hub
- **Prohibited:** a sender never learning delivery
- **Failure conditions:** none
- **Boundaries:** a LAN session appears later
- **Tests:** `core/messaging/src/androidHostTest/kotlin/com/transfer/flash/core/messaging/RealFlashChatRepositoryTest.kt#HUBC a delivery receipt for a hub message goes back through the hub when there is no LAN session`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### MSG-R-015 — Duplicate display names get a 4-character fingerprint suffix; unique names do not

- **Priority:** P2
- **Area / module:** messaging / `:core:messaging`
- **Source of the requirement:** ADR-387 (name change)
- **Enforced at:** `core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/PeerNameDisambiguator.kt:21`
- **Preconditions:** peers with equal names
- **Input:** the people list and group member list
- **Expected output / state change:** suffixes only on visible duplicates
- **Prohibited:** two people indistinguishable
- **Failure conditions:** none
- **Boundaries:** exactly two equal names
- **Tests:** `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/NameDisambiguatorTest.kt#duplicate names get 4-char fingerprint suffix and unique names do not`, `core/messaging/src/commonTest/kotlin/com/transfer/flash/core/messaging/NameDisambiguatorTest.kt#HubFacade People appends 4-char fingerprint suffix only on visible duplicate names`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

---

## SWM — Group swarm file transfer

### SWM-R-001 — Every received piece is hashed against the manifest before it is used; a corrupt server is struck and banned after 3 strikes and nothing corrupt is written

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-070..075; plan SW-6
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriver.kt:482`, `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/StrikeBook.kt:32`
- **Preconditions:** a download in progress
- **Input:** pieces with flipped bytes from one peer
- **Expected output / state change:** each bad piece rejected; the peer banned after 3; zero corrupt writes; pieces fetched elsewhere
- **Prohibited:** writing an unverified piece; trusting a peer's bitfield over the hash
- **Failure conditions:** strike and refetch
- **Boundaries:** exactly 3 strikes
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/sim/SwarmScenariosBasicTest.kt#SIM-06 - corrupt server flips bytes banned after 3 strikes zero corrupt writes`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/StrikeBookTest.kt#strikes accumulate and trigger ban at threshold`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/StrikeBookTest.kt#strikes are isolated by peer and by root`
- **Category:** unit, security, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-002 — A whole-file check runs at finalize: a failure refetches the bad pieces once and then fails as DAMAGED; an empty bad-piece list fails instead of deadlocking; a storage failure is reported as storage, not damage

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-071; ERROR-1052
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/TransferScheduler.kt:289`
- **Preconditions:** a complete download
- **Input:** finalize failing once, twice, with no bad pieces, or with a storage error
- **Expected output / state change:** retry once then DAMAGED; FAILED (not stuck ACTIVE); a storage reason
- **Prohibited:** a damaged file shown as complete; an endless ACTIVE row
- **Failure conditions:** FAILED with a reason
- **Boundaries:** the second failure
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4h - finalize failure retries bad pieces once and then fails DAMAGED`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4i2 - finalize failure with empty badPieces marks FAILED instead of deadlocking in ACTIVE`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4i3 - a finalize the storage layer could not run fails the row as a storage problem, not as damage`
- **Category:** state-machine, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-003 — A full send queue drops piece frames but never a control frame, and frames leave in the order offered

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-320..324 (O08)
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/driver/SwarmSendQueue.kt:63`
- **Preconditions:** a congested peer
- **Input:** a burst of piece and control frames
- **Expected output / state change:** pieces dropped and counted; controls kept and in order
- **Prohibited:** losing a cancel, have or summary
- **Failure conditions:** pieces dropped
- **Boundaries:** exactly full
- **Tests:** `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmSendQueueTest.kt#a full queue drops piece frames but never a control frame`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmSendQueueTest.kt#frames leave in the order they were offered`
- **Category:** unit, concurrency
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-004 — Only a cancel signed by the person who shared the file cancels it everywhere, and it is passed on once; any other cancel is ignored, and a forged one strikes the sender (ban after 3)

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-073 (tombstones)
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/StrikeBook.kt:32`
- **Preconditions:** content shared in a group
- **Input:** a forged cancel; a valid origin cancel
- **Expected output / state change:** forged ignored + strike; valid cancels with the tombstone reason
- **Prohibited:** a member cancelling someone else's file
- **Failure conditions:** strike
- **Boundaries:** 3 forged cancels
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelLifecycleTest.kt#forged cancel signature records strikes and bans peer after 3 strikes`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelLifecycleTest.kt#a verified cancel publishes the Cancelled row with the tombstone reason (B-19)`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4j - forged cancel is ignored and strikes peer`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#another member's signed cancel changes nothing and is neither stored nor passed on`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#a member who only passes on somebody else's false cancel is not struck`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#another member's cancel inside a summary changes nothing and is not repeated in ours`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#a false cancel that arrives before the file does not stop the file or hide the owner's own cancel`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#the owner's cancel that arrives before the file stops it from ever starting`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#another member's cancel for the same bytes does not stop the owner from serving them`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#after a restart a stored cancel counts only when the owner wrote it`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelOwnerTest.kt#the owner's cancel is passed on once however often it arrives`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/sim/SwarmScenariosLifecycleTest.kt#SIM-08b - a cancel among five connected nodes reaches everyone once and then stops`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/sim/SwarmScenariosLifecycleTest.kt#SIM-09 - non-origin forges cancel ignored and transfer completes`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#only an unchanged cancel by the person who shared the file cancels it`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#a false cancel in a summary does not hide the real one that comes later`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** CAUGHT (believing another member's cancel failed two; believing a cancel with a false signature failed two; passing one on every time failed two; forgetting after a restart who the owner is failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### SWM-R-005 — A receiver's local cancel is local only (no wire frames); the origin's cancel signs a tombstone and broadcasts it; a completed receiver keeps its file and stops serving

- **Priority:** P1
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-073
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ContentLifecycleHandler.kt:250`, `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ContentLifecycleHandler.kt:277`
- **Preconditions:** content in progress or complete
- **Input:** local cancel by receiver; origin cancel
- **Expected output / state change:** receiver: no frames; origin: signed tombstone + CANCEL; a completed receiver keeps the file and rejects later requests
- **Prohibited:** a receiver cancelling the file for everyone
- **Failure conditions:** none
- **Boundaries:** USER and DELETED reasons
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4j - receiver local cancel is local only without wire frames`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4j - origin local cancel signs tombstone and broadcasts CANCEL`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelLifecycleTest.kt#completed receiver keeps file on cancel and rejects subsequent piece requests`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmCancelLifecycleTest.kt#origin cancel with USER and DELETED reasons emit corresponding SignTombstone`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#only the owner can say that the source file is gone`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#a declined file is cancelled here only`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#a person can pause, continue and stop their own download without cancelling it for the group`
- **Category:** state-machine
- **Status:** COVERED
- **Mutation:** CAUGHT (sending a person's own stop to the group failed two; believing a false statement about the source failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### SWM-R-006 — A Summary carries at most 64 tombstones (the codec limit); expired tombstones are dropped on tick; cancelled content stays cancelled

- **Priority:** P1
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ERROR-963
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameCodec.kt:33`
- **Preconditions:** a group with many cancelled files
- **Input:** a summary after 65+ cancels; ticks past retention
- **Expected output / state change:** ≤ 64 tombstones per summary; old ones dropped; cancelled stays cancelled
- **Prohibited:** a group unable to send any summary
- **Failure conditions:** none
- **Boundaries:** 64 and 65
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmTombstoneRetentionTest.kt#a summary never carries more tombstones than the codec accepts`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmTombstoneRetentionTest.kt#a tick drops tombstones past their retention`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmTombstoneRetentionTest.kt#a cancelled content stays cancelled after an unrelated tick`
- **Category:** unit, regression(ERROR-963)
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-007 — Serving is guarded: a non-member gets NOT_MEMBER, unknown content UNKNOWN, tombstoned content CANCELLED, disabled serving or an exhausted byte budget BUSY

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-072; GM-5
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ServePolicy.kt:85`, `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ServePolicy.kt:105`, `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ServePolicy.kt:115`
- **Preconditions:** a serving member
- **Input:** requests from non-members, for unknown or cancelled content, with serving off, beyond the budget
- **Expected output / state change:** the matching reject reason; pieces beyond the budget answered BUSY, not dropped
- **Prohibited:** serving a file to a non-member
- **Failure conditions:** reject
- **Boundaries:** a budget smaller than one piece
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/ServePolicyTest.kt#guard - allowed false rejects with NOT_MEMBER`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/ServePolicyTest.kt#guard - unknown content rejects with UNKNOWN`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/ServePolicyTest.kt#guard - tombstoned content rejects with CANCELLED`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/ServePolicyTest.kt#guard - serving disabled rejects with BUSY for 60s`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/ServePolicyTest.kt#rvw22 F5 - pieces that do not fit the remaining byte budget are answered BUSY, not dropped`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/ServePolicyTest.kt#rvw22 F5 - a budget smaller than one piece rejects the whole request BUSY`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-008 — Frames from a non-member apply nothing: a HaveAll is not a delivery and a Summary's tombstone is not applied; a cross-group node never gets another group's root; a node without sw1 never gets FSW1 frames

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-072
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ServePolicy.kt:85`
- **Preconditions:** a non-member or cross-group peer
- **Input:** HaveAll, Summary, requests
- **Expected output / state change:** nothing applied; nothing served
- **Prohibited:** a non-member steering a group's downloads
- **Failure conditions:** ignored
- **Boundaries:** cross-group
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmNonMemberFramesTest.kt#a HaveAll from a non-member is not a delivery`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmNonMemberFramesTest.kt#a Summary from a non-member applies nothing, not even a tombstone it carries`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/sim/SwarmScenariosAdvancedTest.kt#SIM-15 - cross group node never serves G1 root to G2 only member`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/sim/SwarmScenariosAdvancedTest.kt#SIM-14 - node without sw1 never receives FSW1 frames`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-009 — The swarm codec never throws: random bytes, truncations, trailing bytes, duplicate request pieces, invalid UTF-8 and range overflow all decode as Malformed; every frame type round-trips; golden vectors are stable

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** protocol.md "Group swarm wire FSW1 v1"
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameCodec.kt:36`
- **Preconditions:** none
- **Input:** fuzzed and golden inputs
- **Expected output / state change:** Malformed for bad input; equal frames for good; byte-exact golden frames
- **Prohibited:** a crash on hostile input; a silent wire change
- **Failure conditions:** Malformed
- **Boundaries:** truncation at every byte
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmPropertyTest.kt#10000 random byte arrays never throw`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmPropertyTest.kt#every truncation of a valid frame gives malformed`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmPropertyTest.kt#trailing bytes produce malformed`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmPropertyTest.kt#duplicate request pieces produce malformed`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmPropertyTest.kt#all 12 frame types round trip through codec`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmGoldenVectorsTest.kt#golden SUMMARY frame vector`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmGoldenVectorsTest.kt#golden 2-piece manifest canonical bytes and root vector`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a summary holds at most 64 cancels and 256 files with known reasons and states`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a manifest comes in at most 9 parts of 1 to 65536 bytes`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a have lists 1 to 1024 ascending ranges inside the piece limit`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a request and its withdrawal name 1 to 64 real pieces`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a piece carries 1 byte to 1 MiB for a real index`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a refusal names at most 64 real pieces and none when it covers everything`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a signed statement is complete and its fields are within their limits`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a group id is at most 64 bytes`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#bytes after the last field are refused even when the length field counts them`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#a newer version or an unknown type is reported as unknown and not as damage`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/codec/SwarmFrameLimitsTest.kt#this device never builds a frame that the others would refuse`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#damaged and unknown frames are dropped and the next good one is still handled`
- **Category:** property, contract
- **Status:** COVERED
- **Mutation:** CAUGHT (each limit moved by one failed its test; ignoring extra bytes failed one; an exception for a damaged frame failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### SWM-R-010 — After a restart a partial download resumes from persisted bits; a tombstoned partial is deleted; a piece arriving after cancel neither writes nor revives the content; restoring twice keeps the first state

- **Priority:** P0
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-071
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ContentLifecycleHandler.kt:83`
- **Preconditions:** persisted swarm state
- **Input:** restart; late pieces; double restore
- **Expected output / state change:** resume; delete; no revive; idempotent restore
- **Prohibited:** a cancelled file coming back; lost progress
- **Failure conditions:** none
- **Boundaries:** finalize interrupted before restart
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#receiver partial download resumes from the persisted bits and asks the holder for the rest`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#restored content with a persisted tombstone is cancelled and its partial deleted`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#a piece that lands after cancel does not write or revive the content`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#restoring the same content twice keeps the first state`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#complete receiver whose finalize never finished is finalized again`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#an unfinished file is listed even when the restore overtakes the rest of the start`
- **Category:** integration, resilience
- **Status:** COVERED
- **Mutation:** CAUGHT (the order from before `ERROR-1190` failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SWM-R-011 — Losing group membership fails an unfinished download but leaves a finished one alone; a not-member reject backs the requester off

- **Priority:** P1
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-072
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngine.kt:404`
- **Preconditions:** a member that is removed
- **Input:** removal mid-download and after completion
- **Expected output / state change:** unfinished → failed; finished kept; backoff instead of a request every tick
- **Prohibited:** deleting a completed file on removal; request storms
- **Failure conditions:** FAILED
- **Boundaries:** removal exactly at completion
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#losing group membership still fails an unfinished download`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#losing group membership leaves a finished download alone`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmRestartRestoreTest.kt#a not-member reject backs the requester off instead of repeating every tick`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4k - removal drops all content and deletes partials`
- **Category:** state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-012 — An origin whose source file can no longer be read tells requesters GONE and signs a SourceStatus LOST once, sent to every member and remembered across restart; only the origin's status is believed

- **Priority:** P1
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-075
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngine.kt:219`, `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngine.kt:232`
- **Preconditions:** an origin whose file was deleted
- **Input:** requests; a later member connecting; a restart; a status from a non-origin
- **Expected output / state change:** GONE; one signature; LOST to all; ignored from a non-origin
- **Prohibited:** members waiting forever for a gone file; a member faking LOST
- **Failure conditions:** none
- **Boundaries:** a second failed read
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmOriginSourceLostTest.kt#a requester is told GONE when the source cannot be read`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmOriginSourceLostTest.kt#a signed SourceStatus LOST is requested once and then sent to every connected member`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmOriginSourceLostTest.kt#a member that connects later is told the source is lost`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmOriginSourceLostTest.kt#a restarted origin still knows its source is lost and signs the status again`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmOriginSourceLostTest.kt#a receiver ignores a SourceStatus from a member that is not the origin of that content`
- **Category:** integration, state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-013 — Android's system suspend pauses swarm transfers without writing tombstones; retention expiry fails a transfer as EXPIRED

- **Priority:** P1
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-219; plan SW-9
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngine.kt:435`
- **Preconditions:** active swarm transfers
- **Input:** system suspend; retention elapsed
- **Expected output / state change:** suspended, no tombstone; FAILED EXPIRED
- **Prohibited:** a system pause cancelling the file for everyone
- **Failure conditions:** none
- **Boundaries:** the retention boundary
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4n - system suspend suspends transfers with no tombstones`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4m - retention expiry marks transfer FAILED with EXPIRED`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#when the system stops the work the file waits and continues later instead of being cancelled`
- **Category:** state-machine
- **Status:** COVERED
- **Mutation:** CAUGHT (cancelling instead of waiting failed one)
- **Last verified:** 2026-12-31, PASS (Stage 4)

### SWM-R-014 — The group swarm is ON by default on both hosts; an explicit opt-out is stored and wins

- **Priority:** P1
- **Area / module:** swarm / `:core:persistence`, `:desktop`
- **Source of the requirement:** owner decision O-8 (2026-10-19), ADR-070 D7
- **Enforced at:** `core/persistence/src/androidMain/kotlin/com/transfer/flash/core/persistence/settings/FlashSettingsDataStore.kt:260`
- **Preconditions:** a fresh install
- **Input:** read the setting; opt out; read again
- **Expected output / state change:** true; then false kept
- **Prohibited:** a default that silently flips
- **Failure conditions:** none
- **Boundaries:** an existing opt-out across upgrade
- **Tests:** `core/persistence/src/androidHostTest/kotlin/com/transfer/flash/core/persistence/settings/FlashSettingsDataStoreTest.kt#groupSwarmEnabled defaults to TRUE and an explicit opt-out is stored`, `desktop/src/jvmTest/kotlin/com/transfer/flash/desktop/DesktopSettingsStoreTest.kt#groupSwarmDefaultsOnAndPersists`, `TEST-BACKLOG:SWM-46`
- **Category:** unit
- **Status:** COVERED
- **Note:** corrected 2026-12-11 from WEAK: the desktop test exists; an earlier `grep` treated `DesktopSettingsStoreTest.kt` as binary and printed nothing. Use `grep -a` on test files.
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### SWM-R-015 — A request flood from one node is capped by serve slots so other nodes are not starved; an unsolicited or duplicate reject does not drain the request window

- **Priority:** P1
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-320..324
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ServePolicy.kt:141`
- **Preconditions:** several requesting nodes
- **Input:** one node flooding requests; duplicate rejects
- **Expected output / state change:** others still served; in-flight bytes unchanged by a stray reject
- **Prohibited:** one peer starving the group; a stuck window
- **Failure conditions:** none
- **Boundaries:** exactly the slot limit
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/sim/SwarmScenariosAdvancedTest.kt#SIM-16 - request flood from one node serve caps hold others unstarved`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmEngineStepTest.kt#step 4o - unsolicited or duplicate reject does not drain request window in flight bytes`
- **Category:** concurrency, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)
### SWM-R-016 — A cancelled or failed group file can be shared again; a second share of a running one follows the same download

- **Priority:** P1
- **Area / module:** swarm / `:core:swarm`
- **Source of the requirement:** ADR-072 point 5; `ERROR-1181`
- **Enforced at:** `core/swarm/src/commonMain/kotlin/com/transfer/flash/core/swarm/engine/ContentLifecycleHandler.kt:40`
- **Preconditions:** —
- **Input:** the same file shared again after a cancel, after a failure, while it runs and after it arrived
- **Expected output / state change:** a new download after a cancel or failure; the same progress or the finished file otherwise; the old message stays as it was
- **Prohibited:** a share that does nothing; an old cancel stopping the new share; losing what already arrived
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmShareAgainTest.kt#a file its owner cancelled can be shared again and an old copy of the cancel does not stop it`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmShareAgainTest.kt#a file one person cancelled can be shared by somebody else`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmShareAgainTest.kt#a file this person stopped or that ran out of time starts anew when it is shared again`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmShareAgainTest.kt#a second share of a file on its way keeps what arrived and shows the same progress`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmShareAgainTest.kt#a second share of a file that arrived shows as finished at once`, `core/swarm/src/commonTest/kotlin/com/transfer/flash/core/swarm/engine/SwarmShareAgainTest.kt#the same message arriving twice does nothing`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#a file shared twice has a row for each message and both follow the one download`, `core/swarm/src/jvmTest/kotlin/com/transfer/flash/core/swarm/driver/SwarmDriverControlTest.kt#a cancelled file that is shared again moves on in its new row and the old row stays cancelled`
- **Category:** state-machine
- **Status:** COVERED
- **Mutation:** CAUGHT (starting nothing for a cancelled file failed its tests; starting a running file again failed its tests; handling the same message twice failed one)
- **Last verified:** 2026-12-30, PASS (host tests, Linux)

---

## PERS — Local database, migrations, encryption at rest

### PERS-R-001 — Room migrations form an unbroken chain from version 1 to the current version (25) on both hosts, and every step is registered

- **Priority:** P0
- **Area / module:** persistence / `:core:persistence`
- **Source of the requirement:** ADR-352; C1.7 schema rules
- **Enforced at:** `core/persistence/src/androidMain/kotlin/com/transfer/flash/core/persistence/db/FlashMigrations.kt:89`, `core/persistence/src/jvmMain/kotlin/com/transfer/flash/core/persistence/db/FlashJvmMigrations.kt:18`, `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/FlashDatabase.kt:213`
- **Preconditions:** an older database
- **Input:** open with the current build
- **Expected output / state change:** Room validates the upgraded schema; no destructive fallback
- **Prohibited:** wiping a user's chats on upgrade
- **Failure conditions:** the open fails loudly
- **Boundaries:** every version from 1
- **Tests:** `core/persistence/src/androidHostTest/kotlin/com/transfer/flash/core/persistence/db/FlashMigrationsChainTest.kt#migrations form an unbroken chain from version 1 to the current version`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/FlashJvmMigrationsTest.kt#every JVM migration is registered and the chain reaches the current version`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/FlashJvmMigrationsTest.kt#a v1 database upgrades to the current schema and Room validates it`
- **Category:** integration, contract
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### PERS-R-002 — Rows written at v1 survive the whole migration chain with new columns defaulted; legacy group rows read as legacy

- **Priority:** P0
- **Area / module:** persistence / `:core:persistence`
- **Source of the requirement:** ADR-044; ADR-352
- **Enforced at:** `core/persistence/src/jvmMain/kotlin/com/transfer/flash/core/persistence/db/FlashJvmMigrations.kt:18`
- **Preconditions:** a v1/v5 database with rows
- **Input:** upgrade
- **Expected output / state change:** every row kept; defaults applied; v2 columns round-trip
- **Prohibited:** data loss in a migration
- **Failure conditions:** failed open
- **Boundaries:** v5 legacy groups
- **Tests:** `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/FlashJvmMigrationsTest.kt#rows written at v1 survive the whole chain with the new columns defaulted`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/FlashJvmMigrationsTest.kt#a v5 database gains the v2 group columns and its legacy rows read as legacy`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/FlashJvmMigrationsTest.kt#v2 group columns round trip through the DAOs and a rename skips signed rows`
- **Category:** integration, regression
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### PERS-R-003 — The desktop database file is encrypted: not plaintext SQLite on disk, a wrong key fails loudly instead of showing an empty database, and an empty key is refused

- **Priority:** P0
- **Area / module:** persistence / `:core:persistence` (JVM)
- **Source of the requirement:** ADR-131 (CDK); audit S4
- **Enforced at:** `core/persistence/src/jvmMain/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherSQLiteDriver.kt:47`
- **Preconditions:** a file database
- **Input:** write, reopen, open with a wrong key, open with an empty key
- **Expected output / state change:** round-trip; ciphertext on disk; a loud failure; refusal
- **Prohibited:** an empty database shown on a wrong key (silent data loss); a plaintext file
- **Failure conditions:** exception
- **Boundaries:** empty key
- **Tests:** `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherSQLiteDriverTest.kt#an encrypted file database round-trips a row across reopen`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherSQLiteDriverTest.kt#the file on disk is not plaintext SQLite`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherSQLiteDriverTest.kt#the wrong key fails loudly rather than reporting an empty database`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherSQLiteDriverTest.kt#the driver refuses an empty key`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### PERS-R-004 — Every encrypted connection runs with secure_delete on, so deleted rows are zeroed

- **Priority:** P1
- **Area / module:** persistence / `:core:persistence`
- **Source of the requirement:** P0-4 (2026-11-29)
- **Enforced at:** `core/persistence/src/jvmMain/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherSQLiteDriver.kt:73`
- **Preconditions:** an opened database
- **Input:** read PRAGMA secure_delete on pooled connections
- **Expected output / state change:** 1 on every connection
- **Prohibited:** deleted messages recoverable from free pages
- **Failure conditions:** none
- **Boundaries:** pooled connections
- **Tests:** `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/FlashDatabaseOpenSeamTest.kt#opened encrypted connections enable PRAGMA secure_delete`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### PERS-R-005 — A shared JDBC statement survives reset, close and concurrent metadata reads without throwing

- **Priority:** P1
- **Area / module:** persistence / `:core:persistence` (JVM)
- **Source of the requirement:** ERROR log (JDBC driver concurrency)
- **Enforced at:** `core/persistence/src/jvmMain/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherSQLiteDriver.kt:47`
- **Preconditions:** one prepared statement
- **Input:** concurrent metadata reads; reset/close cycles
- **Expected output / state change:** values held; no exception
- **Prohibited:** a desktop crash under load
- **Failure conditions:** none
- **Boundaries:** many coroutines
- **Tests:** `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherStatementConcurrencyTest.kt#concurrent metadata reads on one shared statement never throw`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherStatementConcurrencyTest.kt#metadata survives reset and close via snapshot instead of throwing`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/JdbcCipherStatementConcurrencyTest.kt#sequential prepare-metadata-bind-step-read-reset cycles hold their values`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### PERS-R-006 — Keys, trust state, the device identity, the wrapped database passphrase and the database never leave the device through Auto Backup or device transfer

- **Priority:** P0
- **Area / module:** persistence / `:app`
- **Source of the requirement:** audit S4 (2026-09-23)
- **Enforced at:** `app/src/main/res/xml/data_extraction_rules.xml:19`, `app/src/main/res/xml/backup_rules.xml:8`, `app/src/main/AndroidManifest.xml:95`
- **Preconditions:** `allowBackup="true"`
- **Input:** the backup rule files
- **Expected output / state change:** sharedpref, database, device_* domains, received files and logs excluded in cloud backup, device transfer and legacy backup
- **Prohibited:** keys or the chat database in a cloud backup or a new phone
- **Failure conditions:** none
- **Boundaries:** device-transfer on OEMs that ignore allowBackup
- **Tests:** `app/src/test/java/com/transfer/flash/BackupExclusionRulesTest.kt#cloud backup on Android 12 and later excludes keys, database, received files and logs`, `app/src/test/java/com/transfer/flash/BackupExclusionRulesTest.kt#device transfer on Android 12 and later excludes keys and database`, `app/src/test/java/com/transfer/flash/BackupExclusionRulesTest.kt#Auto Backup on Android 11 and lower excludes keys, database and received files`, `app/src/test/java/com/transfer/flash/BackupExclusionRulesTest.kt#the manifest points at both rule files`
- **Category:** contract, security
- **Status:** COVERED
- **Mutation:** CAUGHT (removing `<exclude domain="sharedpref" path="." />` from `<device-transfer>` failed 1/4 in `BackupExclusionRulesTest`)
- **Last verified:** 2026-12-13, PASS (`:app:testDebugUnitTest` 247/0/0)

### PERS-R-007 — Hub file rows: a finished upload stores its ticket once, a winning cancel is not undone, a replayed ticket is ignored, and pruning keeps rows a visible message still shows

- **Priority:** P1
- **Area / module:** persistence / `:core:persistence`
- **Source of the requirement:** ADR-216/217
- **Enforced at:** `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/HubFileDao.kt:19`
- **Preconditions:** hub_file rows
- **Input:** finish, cancel, replay, prune
- **Expected output / state change:** exactly one ticket; cancel kept; replay ignored; visible rows kept
- **Prohibited:** double tickets; resurrecting a cancelled upload
- **Failure conditions:** none
- **Boundaries:** prune age boundary
- **Tests:** `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/HubFileDaoTest.kt#an upload that finishes stores its ticket once and a cancel that won is not undone`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/HubFileDaoTest.kt#a replayed ticket for the same received file id is ignored`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/HubFileDaoTest.kt#HUBFILE-P4-U02 prune removes only finished rows past the age and files that left the hub`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/HubFileDaoTest.kt#HUBFILE-P4-U05 a finished row that a visible message still shows is kept until the message is gone`
- **Category:** integration
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### PERS-R-008 — Unenrolling wipes every announcement table; the org directory snapshot drops stale serials and hub group rosters are replaced as one set

- **Priority:** P1
- **Area / module:** persistence / `:core:persistence`
- **Source of the requirement:** Plan A3; Plan B B1.3
- **Enforced at:** `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/OrgDirectoryDao.kt:109`, `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/OrgDirectoryDao.kt:153`
- **Preconditions:** an enrolled device
- **Input:** unenrol; a sync batch with stale serials
- **Expected output / state change:** announcements gone; stale rows filtered; rosters replaced atomically
- **Prohibited:** a former organisation's data left behind
- **Failure conditions:** none
- **Boundaries:** partial batch
- **Tests:** `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/HubAnnouncementDaoTest.kt#ANN-U25 unenrol wipes all announcement tables and state`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/OrgDirectoryDaoTest.kt#testApplySyncBatch_staleSerialFiltered`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/OrgDirectoryDaoTest.kt#hubGroupRostersAreReplacedAsOneSetAndWipedWithTheSnapshot`, `core/persistence/src/jvmTest/kotlin/com/transfer/flash/core/persistence/db/OrgDirectoryDaoTest.kt#aSyncThatFailsAtItsLastStepLeavesTheOldListWhole`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** CAUGHT (storing a sync without a transaction failed one)
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)
### PERS-R-009 — An unfinished group file, its progress and the cancels are the same after the next start

- **Priority:** P0
- **Area / module:** persistence / `:core:persistence`, `:core:engine`
- **Source of the requirement:** ADR-071; SW-6
- **Enforced at:** `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/SwarmDao.kt:55`, `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/SwarmDao.kt:85`, `core/engine/src/commonMain/kotlin/com/transfer/flash/core/engine/swarm/RoomSwarmStateStore.kt:32`
- **Preconditions:** —
- **Input:** a database that is closed and opened again, late progress, an entry from a later version, old entries
- **Expected output / state change:** every detail and the largest progress are back; only finished files and cancels older than 37 days are cleared
- **Prohibited:** a lost or restarted download; one bad entry that hides the others
- **Failure conditions:** —
- **Boundaries:** a file of 5 GB; the same file in two groups
- **Tests:** `core/engine/src/jvmTest/kotlin/com/transfer/flash/core/engine/swarm/RoomStoresOnDiskTest.kt#an unfinished group file has every detail and its progress after the next start`, `core/engine/src/jvmTest/kotlin/com/transfer/flash/core/engine/swarm/RoomStoresOnDiskTest.kt#a stored file this version cannot read does not hide the others`, `core/engine/src/jvmTest/kotlin/com/transfer/flash/core/engine/swarm/RoomStoresOnDiskTest.kt#clearing old entries keeps files on their way and cancels that still matter`
- **Category:** persistence
- **Status:** COVERED
- **Mutation:** CAUGHT (taking back progress failed one; stopping at a bad entry failed one; clearing unfinished files failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PERS-R-010 — Every key of a group is kept until the group is forgotten, and the highest number is the current one

- **Priority:** P0
- **Area / module:** persistence / `:core:persistence`, `:core:engine`
- **Source of the requirement:** GM-2
- **Enforced at:** `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/GroupSecretDao.kt:21`, `core/persistence/src/commonMain/kotlin/com/transfer/flash/core/persistence/db/dao/GroupSecretDao.kt:27`
- **Preconditions:** —
- **Input:** keys stored out of order, a restart, and forgetting one of two groups
- **Expected output / state change:** the same keys, the highest one as current; nothing left of the forgotten group, everything of the other
- **Prohibited:** messages that can no longer be opened; a key left behind
- **Failure conditions:** —
- **Boundaries:** a number above 2^31
- **Tests:** `core/engine/src/jvmTest/kotlin/com/transfer/flash/core/engine/swarm/RoomStoresOnDiskTest.kt#the keys of a group are the same after the next start until the group is forgotten`
- **Category:** persistence, security
- **Status:** COVERED
- **Mutation:** CAUGHT (taking the lowest number failed one; leaving the first key behind failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## CALL — Calls and push-to-talk

### CALL-R-001 — With relay-only on, an off-LAN call is placed only through TURN on a healthy hub; otherwise it is refused (never returned Ready with a direct path), and a revoked peer is refused first

- **Priority:** P0
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** ADR-373 (relay-only privacy)
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/HubOffLanCalling.kt:146`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/HubOffLanCalling.kt:119`
- **Preconditions:** relay-only switched on
- **Input:** no TURN; hub down; peer unenrolled; hub without calls; revoked peer
- **Expected output / state change:** refused with the relay-only cause; Ready and relayed only with TURN + hub; a LAN call keeps forced relay
- **Prohibited:** leaking the user's IP address to a peer against their setting
- **Failure conditions:** refused
- **Boundaries:** LAN call with relay-only
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/RelayOnlyPrivacyTest.kt#a relay-only switch with no TURN refuses off-LAN eligibility even when the hub is healthy`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/RelayOnlyPrivacyTest.kt#a relay-only off-LAN call to a disconnected hub is refused instead of returned Ready`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/RelayOnlyPrivacyTest.kt#a relay-only off-LAN call with TURN and a healthy hub is Ready and relayed`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/RelayOnlyPrivacyTest.kt#a relay-only LAN call keeps the forced relay and is not treated as off-LAN`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/RelayOnlyPrivacyTest.kt#a revoked peer is refused before the relay question`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/RelayOnlyPrivacyTest.kt#the refusal copy names the relay-only cause`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### CALL-R-002 — ENDED is terminal: a late status or refresh never turns an ended call live, a hang-up after the end reports nothing live, and later calls ring

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** ADR-060 (ERROR-086)
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashGroupCallSession.kt:2764`
- **Preconditions:** an ended call
- **Input:** late status frames; hangUp; a new invite
- **Expected output / state change:** stays ENDED; a new call rings; the coordinator is freed
- **Prohibited:** an unclosable call; a ghost live call
- **Failure conditions:** none
- **Boundaries:** an invite while the ended session still holds the slot
- **Tests:** `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashCallStatusTest.kt#an ended call is not turned live again by a late status`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorGroupEndTest.kt#hangUp after a group call has ended does not report a live call and later calls ring`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorGroupEndTest.kt#an invite that arrives while an ended group session still holds the slot rings instead of being declined busy`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorGroupEndTest.kt#a ringing group call the caller hangs up on ends and frees the coordinator at once`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorGroupEndTest.kt#an unanswered group call stops ringing by itself and the overlay clears`
- **Category:** state-machine, regression(ERROR-086)
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### CALL-R-003 — Group call membership comes from the roster: invites naming or coming from a device outside the group are dropped, and a relayed join of an outsider is ignored

- **Priority:** P0
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** ADR-061 (ERROR-088)
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashGroupCallSession.kt:140`
- **Preconditions:** a group call
- **Input:** invites naming outsiders; an invite from an outsider; a relayed join
- **Expected output / state change:** no tile; dropped; ignored
- **Prohibited:** an outsider joining a group call
- **Failure conditions:** dropped
- **Boundaries:** a call where no listed device is a member
- **Tests:** `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallMembershipFilterTest.kt#an invite naming a device outside the group gives it no tile`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallMembershipFilterTest.kt#a relayed join of a device outside the group is ignored`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallMembershipFilterTest.kt#an invite from a device outside the group is dropped`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorGroupReachTest.kt#a group call is not started when none of the listed devices is a member`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorGroupReachTest.kt#a group call is not joined when none of the listed devices is a member`
- **Category:** integration, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### CALL-R-004 — Busy protection: a 1:1 call protects its peer, a group call its participants (not the group id, not left or only-invited members), and an ended call protects nobody

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** ADR-060
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/model/FlashCallModels.kt:204`
- **Preconditions:** calls in each state
- **Input:** the busy set
- **Expected output / state change:** exactly the protected peers
- **Prohibited:** declining calls busy because of an ended or foreign call
- **Failure conditions:** none
- **Boundaries:** dialing and ringing states
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/FlashCallBusyPeersTest.kt#a one to one call protects its peer`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/FlashCallBusyPeersTest.kt#an ended call protects nobody`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/FlashCallBusyPeersTest.kt#a group call protects its participants and not the group id`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/FlashCallBusyPeersTest.kt#in a live group call a member who is only invited or has left is not protected`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/FlashCallBusyPeersTest.kt#while a group call is dialing or ringing the people it waits for are protected`
- **Category:** unit, state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### CALL-R-005 — A refused or busy microphone ends the call with its own reason and no camera retry; a missing native library is not blamed on the device

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** ADR-078 (ERROR-105)
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashCallSession.kt:1514`
- **Preconditions:** a call starting
- **Input:** microphone refused; library missing
- **Expected output / state change:** the matching end reason; no retry loop
- **Prohibited:** a misleading failure message
- **Failure conditions:** the call ends
- **Boundaries:** voice calls never retry
- **Tests:** `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/MediaAcquireTest.kt#a refused microphone ends the call without a pointless camera retry`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/MediaAcquireTest.kt#a voice call never retries and maps the microphone failure`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/MediaAcquireTest.kt#a missing native library is not blamed on a device`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### CALL-R-006 — Push-to-talk floor: the lower device id wins a claim inside the 1.5 s collision window; an established talk does not yield to a late claim; only the holder's own stop ends a talk

- **Priority:** P1
- **Area / module:** PTT / `:core:ptt`
- **Source of the requirement:** ADR-058
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:279`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:306`
- **Preconditions:** two devices pressing at once
- **Input:** claims inside and outside the window; foreign stops
- **Expected output / state change:** deterministic winner; talk kept; foreign stop ignored
- **Prohibited:** two talkers at once; a stranger cutting a talk
- **Failure conditions:** ignored
- **Boundaries:** exactly 1,500 ms
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#listenerSwitchesToTheLowerIdWhenItsClaimArrivesInsideTheCollisionWindow`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#listenerKeepsTheCurrentTalkerForAHigherIdOrALateClaim`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#higherIdLocalClaimYieldsToLowerIdRemoteClaim`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#establishedTalkDoesNotYieldToLateLowerIdStart`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#foreignStopCannotEndOurTalk`
- **Category:** state-machine
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)
### CALL-R-007 — A call message counts only when the device that sent it is the one it names

- **Priority:** P0
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `docs/protocol.md` (calls)
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallCoordinator.kt:623`
- **Preconditions:** —
- **Input:** a call message that names another device
- **Expected output / state change:** dropped
- **Prohibited:** ringing, or ending a call, in the name of someone else
- **Failure conditions:** —
- **Boundaries:** a relayed group join is checked against the member list instead
- **Tests:** `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorSecurityTest.kt#onInboundText rejects 1_1 invite when claimed from does not match transport peerId`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorSecurityTest.kt#onInboundText rejects group call frames when claimed from does not match transport peerId`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorSecurityTest.kt#onInboundText accepts valid 1_1 signaling from matching transport peer`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/CallCoordinatorSecurityTest.kt#onInboundText rejects GroupPresence and GroupQuery from untrusted peers`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (believing the name failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-008 — A call message through the hub is taken once, in order, within its lifetime, and never for an ended call or a removed device

- **Priority:** P0
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `docs/protocol.md` (calls)
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/HubOffLanCalling.kt:387`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/HubOffLanCalling.kt:390`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/HubOffLanCalling.kt:409`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/HubOffLanCalling.kt:393`
- **Preconditions:** —
- **Input:** a repeated, late, early or out-of-order message
- **Expected output / state change:** refused with its own reason
- **Prohibited:** an old invite ringing again
- **Failure conditions:** —
- **Boundaries:** 30 s of clock difference
- **Tests:** `core/calling/src/jvmTest/kotlin/com/transfer/flash/core/calling/OffLanCallSignalingTest.kt#offLan signal guard rejects expired, skewed, replayed, stale sequence, and terminal signals`, `core/calling/src/jvmTest/kotlin/com/transfer/flash/core/calling/OffLanCallSignalingTest.kt#coordinator handles off-LAN ring, decline idempotency, late signals, and active teardown on peer revocation`, `core/calling/src/jvmTest/kotlin/com/transfer/flash/core/calling/OffLanCallSignalingTest.kt#revoking peer terminates active group call leg and blocks late group signaling`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (taking the same number twice failed one; listening to a removed device failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-009 — An unanswered call stops by itself and says so on both sides

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `FlashCallSession` KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashCallSession.kt:128`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashGroupCallSession.kt:3398`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashGroupCallSession.kt:3395`
- **Preconditions:** —
- **Input:** nobody answers
- **Expected output / state change:** the ring ends, the caller sees "no answer", the invited people are told
- **Prohibited:** ringing for ever
- **Failure conditions:** —
- **Boundaries:** 45 s; 30 s for a group call
- **Tests:** `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashCallSessionTest.kt#outgoing_dialTimeout_endsWithNoAnswer`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallEndTest.kt#anIncomingCallNobodyAnswersStopsRingingByItself`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallEndTest.kt#anOutgoingCallNobodyAnswersEndsAndTellsTheInvitees`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallEndTest.kt#everyInviteeDecliningEndsTheOutgoingCallAtOnce`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (a call that rings on failed one; a group ring that goes on failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-010 — A voice call holds 12 people and a video call 8; the next one is told it is full

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `FlashCallLimits` KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/model/FlashCallModels.kt:237`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/model/FlashCallModels.kt:238`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashGroupCallSession.kt:1039`
- **Preconditions:** —
- **Input:** someone joins a full call
- **Expected output / state change:** they leave with the reason "full"
- **Prohibited:** a device that is still ringing turning people away
- **Failure conditions:** —
- **Boundaries:** 8 and 12
- **Tests:** `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallSessionTest.kt#aFullVoiceCallTurnsANewJoinerAway`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallSessionTest.kt#aVideoCallIsFullAtEight`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallSessionTest.kt#aRingingDeviceNeverTurnsAnyoneAway`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashGroupCallSessionTest.kt#beingToldTheCallIsFullLeavesWithTheFullReason`
- **Category:** boundary
- **Status:** COVERED
- **Mutation:** CAUGHT (9 failed one; 13 failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-011 — On a bad link a call gives up video step by step before voice, and takes it back more slowly

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `CallQualityGovernor` KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallQualityGovernor.kt:143`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallQualityGovernor.kt:153`
- **Preconditions:** —
- **Input:** jitter, loss or delay over the limit
- **Expected output / state change:** one step down after 2 bad seconds, one step up after 5 good ones and a pause
- **Prohibited:** video that switches on and off, or a clock change skipping the pause
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallQualityGovernorTest.kt#sustained trouble walks the ladder one rung at a time and stops at the bottom`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallQualityGovernorTest.kt#recovery is strictly slower than degradation`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallQualityGovernorTest.kt#a step down holds recovery off for the cooldown`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallQualityGovernorTest.kt#a backwards clock step does not bypass the recovery cooldown`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallQualityGovernorTest.kt#a sample that measured nothing is not treated as clean`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (no pause failed two; reading nothing as good failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-012 — A busy or hot device sends less video at once and more only after 30 quiet seconds

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `CallLoadGovernor` KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallLoadGovernor.kt:73`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallLoadGovernor.kt:85`
- **Preconditions:** —
- **Input:** high processor use, or heat
- **Expected output / state change:** one step down per window; heat acts at once
- **Prohibited:** reacting to a short spike
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallLoadGovernorTest.kt#sustainedHighCpuStepsDownOneRungPerWindow`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallLoadGovernorTest.kt#aShortSpikeDoesNothing`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallLoadGovernorTest.kt#recoveryNeedsThirtyQuietSeconds`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallLoadGovernorTest.kt#heatIsAnImmediateFloorAndReleasesWithIt`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (ignoring severe heat failed one; no wait failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-013 — In a group call video goes only to people who asked for it, up to the limit, and never while the camera is off

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `docs/calling/GROUP-VIDEO-PLAN.md` §4.2
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/GroupVideoRouter.kt:315`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/GroupVideoRouter.kt:227`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/GroupVideoRouter.kt:317`
- **Preconditions:** —
- **Input:** requests for video
- **Expected output / state change:** granted while there is room; the next person is told, and asked again when room frees up
- **Prohibited:** sending video nobody watches
- **Failure conditions:** —
- **Boundaries:** whoever is speaking makes room by dropping its oldest unpinned watcher
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/GroupVideoRouterTest.kt#nobody who wants nothing is sent anything`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/GroupVideoRouterTest.kt#each receiver gets what it asked for, and only that`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/GroupVideoRouterTest.kt#the send cap turns the extra watcher down and it takes the next participant`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/GroupVideoRouterTest.kt#room frees up, the turned-down watcher is told and gets the video`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/GroupVideoRouterTest.kt#a talking sender at its cap makes room by dropping its oldest unpinned watcher`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/GroupVideoRouterTest.kt#camera off turns requests down until the camera is back`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (one too many failed one; not making room failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-014 — The latest screen share wins on every device, also when two start together

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `ShareArbiter` KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/ScreenShare.kt:296`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/ScreenShare.kt:203`
- **Preconditions:** —
- **Input:** two people share at once
- **Expected output / state change:** all devices show the same presenter
- **Prohibited:** a second share starting while one is running or closing
- **Failure conditions:** —
- **Boundaries:** equal start times are decided by device id
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/ScreenShareTest.kt#the latest start is the presenter`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/ScreenShareTest.kt#equal starts are broken by device id so every device agrees`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/ScreenShareTest.kt#a second start is refused while one is running or closing`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/ScreenShareTest.kt#a take-over beats the share it replaces even when the clocks disagree`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (no tie-break failed one; starting while closing failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-015 — Stopping a share always closes the capture, also when it never delivered a picture or the call ends first

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `FlashCallSession` share KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashCallSession.kt:911`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/ScreenShare.kt:227`
- **Preconditions:** —
- **Input:** a capture that hangs, a cancelled start, or the call ending
- **Expected output / state change:** the share returns to idle and the capture is closed
- **Prohibited:** a screen that goes on being captured
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashScreenShareStopTest.kt#1 to 1 a capture that never delivers a frame is stopped to the end by the watchdog`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashScreenShareStopTest.kt#group a capture that never delivers a frame is stopped to the end by the watchdog`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashScreenShareStopTest.kt#1 to 1 ending the call while sharing closes the capture even though the sender is gone`, `core/calling/src/androidHostTest/kotlin/com/transfer/flash/core/calling/FlashScreenShareStopTest.kt#group ending the call while sharing closes the capture even though the senders are gone`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (not stopping it failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-016 — A reaction shows once, and a person can send one every 400 ms

- **Priority:** P2
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `CallStatusBook` KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallStatusBook.kt:83`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallStatusBook.kt:89`
- **Preconditions:** —
- **Input:** repeated or very fast reactions
- **Expected output / state change:** each number shows once; faster ones are dropped
- **Prohibited:** flooding the screen, or a clock change freezing them
- **Failure conditions:** —
- **Boundaries:** at most 8 on screen
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallStatusBookTest.kt#a reaction is accepted once per sequence number`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallStatusBookTest.kt#a flooding peer is held to one reaction per gap`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallStatusBookTest.kt#a backwards clock step does not freeze a peer's reactions`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallStatusBookTest.kt#reactions expire and the list is capped`
- **Category:** abuse
- **Status:** COVERED
- **Mutation:** CAUGHT (showing a repeat failed one; freezing after a clock change failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### CALL-R-017 — A call inside the local network contacts no relay server

- **Priority:** P1
- **Area / module:** calls / `:core:calling`
- **Source of the requirement:** `CallIcePolicy` KDoc
- **Enforced at:** `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallIcePolicy.kt:81`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/PeerCallIceResolver.kt:51`
- **Preconditions:** —
- **Input:** a call to a device on the same network
- **Expected output / state change:** no relay settings are fetched and none are used
- **Prohibited:** waiting for the hub, or telling it about the call
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/LanCallNeverTouchesTurnTest.kt#aLanCallFetchesNothingAndGathersWithNoIceServers`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/LanCallNeverTouchesTurnTest.kt#aDeviceWithoutAHubReadsNoConfigurationAtAll`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/PeerCallIceResolverTest.kt#anOrdinaryLanCallNeverWaitsOnTheHub`, `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/CallIcePolicyTest.kt#a direct route gathers nothing because there is no round trip to hide`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (asking the hub failed one; reading settings without a hub failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## PTT — Push-to-talk

### PTT-R-001 — A ping or a talk counts only from a trusted device that names itself

- **Priority:** P0
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** ADR-026; `PttSessionEngine` KDoc
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:322`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:350`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:346`
- **Preconditions:** —
- **Input:** a message in the name of another device, or from a stranger
- **Expected output / state change:** dropped, and not passed on to another part of the app
- **Prohibited:** a stranger making the phone speak or ring
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#ping claiming another device is consumed and dropped`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#ping from an untrusted peer is consumed and dropped`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#session control frame claiming another device is consumed and dropped`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#session control frame from an untrusted peer is consumed and dropped`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#replayed ping is consumed but emitted only once`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#a talk from a stranger or in another device's name is never heard`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (believing every ping failed two; a talk from a stranger failed one; a talk in another name failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-002 — The microphone is sent only to trusted devices, never to this device itself

- **Priority:** P0
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** RVW22 F9
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:691`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:298`
- **Preconditions:** —
- **Input:** a press while strangers are online too
- **Expected output / state change:** only trusted devices hear it
- **Prohibited:** speech reaching a device that was never accepted
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#a press never sends the microphone to this device itself or to an untrusted peer`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#sendPing fans one frame out to trusted online peers only`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#sendPing skips untrusted online peers`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (sending to everyone failed one; a ping to strangers failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-003 — Only the current speaker of the current talk is played

- **Priority:** P0
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** `docs/protocol.md` (push-to-talk); `PttSessionEngine` KDoc
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:442`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:441`
- **Preconditions:** —
- **Input:** sound from another device or an earlier talk
- **Expected output / state change:** dropped
- **Prohibited:** two people mixed, or someone speaking into a talk that is not theirs
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#only audio of the live session from the holder reaches playout`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#matchingSessionStopFromNonHolderIsIgnored`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#matchingSessionActivityFromNonHolderIsIgnored`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (playing anyone failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-004 — A call always wins: it refuses a press, ignores an incoming talk and ends a running one

- **Priority:** P1
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** ADR-026; ADR-032
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:264`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:358`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:257`
- **Preconditions:** —
- **Input:** push-to-talk during a call, or a call during a talk
- **Expected output / state change:** the call keeps the microphone and the speaker
- **Prohibited:** talk sound inside a phone call
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#press during a call reports CALL_ACTIVE`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#a Start while a call is active is ignored`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#a call starting ends a talk session`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#callStartedTearsTalkDown`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#callStartedWhileListeningSendsLeave`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (talking during a call failed one; playing a talk during a call failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-005 — Only one thing records at a time: a talk or one voice message

- **Priority:** P1
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** ADR-032
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:483`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:232`
- **Preconditions:** —
- **Input:** a press while recording, or recording while talking
- **Expected output / state change:** the second one is refused and says why
- **Prohibited:** two recorders sharing the microphone, or one screen freeing the lock of another
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#press with a live voice-note lease is refused`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineTest.kt#lease acquisition is refused while another lease is held`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (two recordings at once failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-006 — One talk lasts at most 60 seconds, with a warning at 45

- **Priority:** P1
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** `PttFloorMachine` KDoc
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:242`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:250`
- **Preconditions:** —
- **Input:** a button that stays pressed
- **Expected output / state change:** one warning, then the talk ends for everyone
- **Prohibited:** a stuck button holding the channel
- **Failure conditions:** —
- **Boundaries:** 45 s and 60 s
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#burstWarnsOnceThenCaps`
- **Category:** boundary
- **Status:** COVERED
- **Mutation:** CAUGHT (no limit failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-007 — A listener is freed when the speaker disappears: at once when the connection drops, else after 5 silent seconds

- **Priority:** P1
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** `PttFloorMachine` KDoc
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:352`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttSessionEngine.kt:474`
- **Preconditions:** —
- **Input:** a speaker whose device dies or leaves
- **Expected output / state change:** listening ends and says so
- **Prohibited:** a listener stuck on "listening"
- **Failure conditions:** —
- **Boundaries:** 5 s; sound counts as a sign of life
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachineTest.kt#heartbeatOrAudioRefreshesAndTimeoutFires`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#onPeerDisconnected frees stalled listening floor immediately without 5s timeout`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#onPeerDisconnected removes dropped listener from talker fan-out`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttSessionEngineSessionTest.kt#received audio keeps the listening session past the heartbeat timeout`
- **Category:** resilience
- **Status:** COVERED
- **Mutation:** CAUGHT (waiting on failed one; ignoring the drop failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-008 — A talk with a sound format this app does not know, or a damaged packet, is refused

- **Priority:** P1
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** `docs/protocol.md` (push-to-talk); `PttSessionEngine` KDoc
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/protocol/PttSessionCodec.kt:71`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/protocol/PttAudioFrame.kt:140`
- **Preconditions:** —
- **Input:** a strange rate or packet length, or bytes cut short
- **Expected output / state change:** dropped
- **Prohibited:** noise in the speaker, or a crash
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/protocol/PttSessionCodecTest.kt#outOfRangeAudioParamsAreRejected`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/protocol/PttSessionCodecTest.kt#missingOrBlankFieldsAreRejected`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/protocol/PttAudioFrameTest.kt#corruptFramesAreRejected`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/protocol/PttAudioFrameTest.kt#negotiatedPcmSizeIsEnforced`
- **Category:** wire
- **Status:** COVERED
- **Mutation:** CAUGHT (any rate failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### PTT-R-009 — Lost, late or doubled packets never stall the sound: a short gap is softened and a long one is silent

- **Priority:** P2
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** RVW22 F27, F46
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttJitterBuffer.kt:82`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/PttPlayoutCore.kt:81`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttJitterBuffer.kt:98`
- **Preconditions:** —
- **Input:** packets missing, out of order or twice
- **Expected output / state change:** the rest plays in order; a gap repeats the last packet more softly, then falls silent
- **Prohibited:** a buzzing loop, or dropping the packet about to play
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttJitterBufferTest.kt#a packet whose slot has passed is late`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttJitterBufferTest.kt#a duplicate is counted, not queued twice`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttJitterBufferTest.kt#overflow drops the newest arrival, never the packet about to play`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttPlayoutCoreTest.kt#a long gap fades to silence instead of looping the last packet`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/PttPlayoutCoreTest.kt#a missing packet is concealed by repeating the last one at half level`
- **Category:** resilience
- **Status:** COVERED
- **Mutation:** CAUGHT (queueing a late packet failed one; looping on failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)
### PTT-R-010 — However talking or listening ends, the microphone or the loudspeaker is switched off; an event that does not belong changes nothing

- **Priority:** P0
- **Area / module:** push-to-talk / `:core:ptt`
- **Source of the requirement:** ADR-032
- **Enforced at:** `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:215`, `core/ptt/src/commonMain/kotlin/com/transfer/flash/core/ptt/floor/PttFloorMachine.kt:311`
- **Preconditions:** —
- **Input:** idle, talking and listening with each of 22 events, among them those of an old session and of someone else
- **Expected output / state change:** the written table; off on every way out
- **Prohibited:** an open microphone after the talk ended
- **Failure conditions:** —
- **Boundaries:** two people press at once; the end of the window for that
- **Tests:** `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorTransitionTableTest.kt#everyStateAnswersEveryEventAsWrittenHere`, `core/ptt/src/commonTest/kotlin/com/transfer/flash/core/ptt/floor/PttFloorTransitionTableTest.kt#leavingAStateAlwaysSwitchesOffWhatItSwitchedOn`
- **Category:** state machine, privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (leaving the microphone on when it is refused failed two; ending when someone else disconnects failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## RADIO — Radio data link

### RADIO-R-001 — Radio frames are encrypted and authenticated: no plaintext on the air, every bit flip is rejected, a stranger's key is unknown and a reflected frame is not accepted by its author

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ADR-101; RADIO-WIRE-FORMAT.md
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/wire/RadioSession.kt:224`
- **Preconditions:** two paired stations
- **Input:** frames with flipped bits; from another key; reflected
- **Expected output / state change:** only genuine frames accepted
- **Prohibited:** forged or readable radio traffic
- **Failure conditions:** rejected
- **Boundaries:** every bit position
- **Tests:** `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#noPlaintextOnTheAir`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#everyBitFlipIsRejected`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#aStrangerWithAnotherKeyIsUnknown`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#aReflectedFrameIsNotAcceptedByItsAuthor`
- **Category:** unit, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### RADIO-R-002 — A replayed radio frame is rejected, also after a restart, and an old captured frame is rejected once the window has moved on

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ADR-101
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/wire/RadioSession.kt:263`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/wire/RadioSession.kt:348`
- **Preconditions:** a paired station
- **Input:** a replayed frame; restart; an old capture
- **Expected output / state change:** rejected
- **Prohibited:** replaying a captured message
- **Failure conditions:** rejected
- **Boundaries:** window edge
- **Tests:** `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#replayedFrameIsRejectedAndSurvivesARestart`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#anOldCapturedFrameIsRejectedOnceTheWindowMovedOn`
- **Category:** unit, security, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### RADIO-R-003 — A body larger than the limit is refused (not truncated); a large body is segmented with every frame within the budget; a lost segment never yields a message; out-of-order and duplicate segments reassemble

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** RADIO-WIRE-FORMAT.md
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/wire/RadioSession.kt:168`
- **Preconditions:** a paired station
- **Input:** oversize body; segmented body with loss, reordering, duplicates
- **Expected output / state change:** refused; frames within 28-byte overhead budget; no partial message; correct reassembly
- **Prohibited:** a truncated or corrupted message delivered
- **Failure conditions:** refused
- **Boundaries:** 192-byte segment boundary
- **Tests:** `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#tooLargeIsRefusedNotTruncated`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#bodyAbove192BytesIsSegmentedAndEveryFrameFitsTheBudget`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#aLostSegmentNeverYieldsAMessage`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioSessionTest.kt#segmentsMayArriveOutOfOrderAndDuplicated`
- **Category:** unit, resilience
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### RADIO-R-004 — The pending-ack table is bounded (oldest evicted), forgets entries past the TTL, and an expired entry cannot produce a delivery receipt

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ADR-229
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/chat/PendingAckTable.kt:54`
- **Preconditions:** outstanding radio messages
- **Input:** many sends; time passing; a late ack
- **Expected output / state change:** bounded size; expiry; no receipt from an expired entry
- **Prohibited:** a false Delivered tick
- **Failure conditions:** none
- **Boundaries:** exactly max entries
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/PendingAckTableTest.kt#keepsAtMostItsMaximumAndEvictsTheOldest`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/PendingAckTableTest.kt#forgetsAnEntryOlderThanTheTtl`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/PendingAckTableTest.kt#anExpiredEntryCannotProduceADeliveryReceipt`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/PendingAckTableTest.kt#anUnknownCounterIsHarmless`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### RADIO-R-005 — The radio crypto primitives match published test vectors (HKDF RFC 5869, HMAC RFC 4231, AES-256-GCM NIST) and a forged AEAD returns null instead of throwing

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ADR-101
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/wire/RadioSession.kt:98`
- **Preconditions:** none
- **Input:** published vectors; a forged tag
- **Expected output / state change:** byte-exact results; null on forgery
- **Prohibited:** a silently wrong primitive
- **Failure conditions:** null
- **Boundaries:** empty salt and info
- **Tests:** `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioCryptoVectorsTest.kt#hkdfRfc5869TestCase1`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioCryptoVectorsTest.kt#hkdfRfc5869TestCase3EmptySaltAndInfo`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioCryptoVectorsTest.kt#hmacSha256Rfc4231TestCase2`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioCryptoVectorsTest.kt#aes256GcmNistTestCase16`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/wire/RadioCryptoVectorsTest.kt#aeadOpenReturnsNullOnForgeryInsteadOfThrowing`
- **Category:** unit, contract, security
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)

### RADIO-R-006 — KISS framing escapes FEND/FESC, round-trips every byte value, tolerates any fragmentation and ignores garbage before the first FEND

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** KISS TNC spec; ADR-214
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/kiss/KissFrameCodec.kt:90`
- **Preconditions:** none
- **Input:** every byte value; fragmented streams; garbage
- **Expected output / state change:** exact round trip; garbage counted and ignored
- **Prohibited:** a corrupted frame on a serial link
- **Failure conditions:** ignored
- **Boundaries:** runs of FEND
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/kiss/KissFrameCodecTest.kt#decoderRoundTripEveryByteValue`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/kiss/KissFrameCodecTest.kt#decoderToleratesAnyFragmentation`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/kiss/KissFrameCodecTest.kt#fendInDataIsEscaped`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/kiss/KissFrameCodecTest.kt#garbageBeforeFirstFendIsCountedAndIgnored`
- **Category:** unit, property
- **Status:** COVERED
- **Mutation:** not run
- **Last verified:** 7e7c9b9c, 2026-12-10, PASS (Stage 0)
### RADIO-R-007 — With the radio switched off nothing is opened, searched for or sent, and a link opens only after the person confirms it

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** RAD plan, connect rules
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngine.kt:242`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManager.kt:397`
- **Preconditions:** —
- **Input:** a message or a scan while the switch is off
- **Expected output / state change:** refused as "not connected"
- **Prohibited:** a radio that transmits or searches by itself
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU06_gatewayOff_refusedWithNotConnected`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#radlnkU03_whileSwitchOffNothingOpensScansOrPolls`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#radlnkU01_nothingOpenedBeforeUserConfirmation`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/connect/RadioConnectLogicTest.kt#radconlU03NeverOpenLinkBeforeExplicitConfirmation`
- **Category:** privacy
- **Status:** COVERED
- **Mutation:** CAUGHT (sending while off failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-008 — Encrypted radio needs a recorded confirmation that it is allowed, and a test message also needs a tap and a real call sign

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** RAD plan, authorisation
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/connect/RadioAuthorisationGate.kt:57`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManager.kt:399`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/connect/RadioCallsign.kt:24`
- **Preconditions:** —
- **Input:** sending without one of these
- **Expected output / state change:** refused with the reason
- **Prohibited:** transmitting without permission, or as N0CALL
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU09_profileM_refusedWithoutRecordedConfirmation`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#radlnkU08_profileMRequiresValidAuthorizationConfirmationDate`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#radlnkU09a_noDataFrameUnlessConnectedConfirmedAuthorisedAndValid`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#radwireU27_testMessageNeedsAValidCallsign_neverGoesOutAsNocall`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/connect/RadioCallsignTest.kt#radwireU26b_everythingElseIsRefused`
- **Category:** permission
- **Status:** COVERED
- **Mutation:** CAUGHT (no confirmation needed failed one; sending without a tap failed one; accepting a placeholder failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-009 — A radio message shows as delivered only after the recipient's own signed answer; a repeat is answered again and stored once

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ERROR-869; ERROR-870
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngine.kt:503`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngine.kt:532`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngine.kt:283`
- **Preconditions:** —
- **Input:** a lost answer, a retry, or a captured frame played again
- **Expected output / state change:** one message at the recipient, and "delivered" once its answer arrives
- **Prohibited:** two copies, or "delivered" without an answer
- **Failure conditions:** —
- **Boundaries:** a message with a missing part is never answered
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU05_deliveredOnlyOnCryptographicAck_mutationCheck`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU12_aRetryResendsTheSameFrameSoThePeerKeepsOneMessage`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU13_aRetransmissionIsAcknowledgedAgain`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU14_aRetransmittedSegmentOfAnIncompleteMessageIsNotAcknowledged`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU03_duplicateFrames_deliveredOnlyOnceToChat`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (not answering a repeat failed one; encoding a retry anew failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-010 — A message is refused, not lost, when the radio is on the signed clear-text profile

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ERROR-869
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngine.kt:267`
- **Preconditions:** —
- **Input:** sending on Profile A
- **Expected output / state change:** refused, and the text says which profile to choose
- **Prohibited:** a message that waits for an answer for ever
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU08_profileARefusedBecauseAFlashStationCannotVerifySignedFrames`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (sending anyway failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-011 — A message number is never used twice with the same key, also after a crash or a lost store

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** `SendCounter` KDoc
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/RadioState.kt:117`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/RadioState.kt:115`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/RadioState.kt:111`
- **Preconditions:** —
- **Input:** the app dies between using and saving a number
- **Expected output / state change:** the next number is higher
- **Prohibited:** encrypting two messages with the same number
- **Failure conditions:** —
- **Boundaries:** it stops at the end of the range and asks for a new pairing
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/RadioStateTest.kt#sendCounterNeverReusesAfterACrash`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/RadioStateTest.kt#sendCounterFloorCoversALostStore`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/RadioStateTest.kt#sendCounterStopsAtUint32`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/RadioStateTest.kt#sendCounterIsStrictlyIncreasing`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/PersistentRadioStoreTest.kt#testCrashBetweenCounterUsedAndCounterStored_MutationCheck`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/PersistentRadioStoreTest.kt#testCounterReservationAndRestartJump`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (saving too late failed one; running past the end failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-012 — Transmissions leave room for others: a gap and a random wait after each one, a bounded queue, and emergencies first

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** `TxPacingPolicy` KDoc
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/TxPacing.kt:59`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/KissTncDriver.kt:234`
- **Preconditions:** —
- **Input:** many messages at once
- **Expected output / state change:** sent one after another; the one too many is refused at once
- **Prohibited:** blocking the channel, or a queue that grows for ever
- **Failure conditions:** —
- **Boundaries:** 16 waiting
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/KissTncDriverTest.kt#pacingSpacesTransmissionsByAirtimeGapAndJitter`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/KissTncDriverTest.kt#aFullQueueRefusesInsteadOfGrowing`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/chat/RadioChatEngineTest.kt#radchatU10_priorityOrdering_emergencyPreemptsText`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (no gap failed one; one too many failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-013 — A radio that drops is tried again with growing waits, which start over only after a link that worked

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** `KissTncDriver` KDoc; NET-01
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/KissTncDriver.kt:293`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManager.kt:520`
- **Preconditions:** —
- **Input:** a radio that is switched off, or accepts and drops at once
- **Expected output / state change:** slower attempts, then a slow check in the background; it returns by itself
- **Prohibited:** trying every second for ever
- **Failure conditions:** —
- **Boundaries:** 5 attempts
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/KissTncDriverTest.kt#aRadioThatConnectsAndDropsAtOnceIsRetriedWithGrowingBackoff`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/KissTncDriverTest.kt#aLinkThatStayedUpLongEnoughStartsTheBackoffOver`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/KissTncDriverTest.kt#aLinkThatDeliveredAFrameStartsTheBackoffOver`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#radlnkU05_reconnectLimitStopsRetryingAndPromptsReconnect`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#transient disconnect past maxRetryAttempts recovers automatically via slow background probe`
- **Category:** resilience
- **Status:** COVERED
- **Mutation:** CAUGHT (starting over at once failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-014 — A radio is suggested only when exactly one paired device fits; otherwise the person chooses

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** `RadioCandidateRanker` KDoc
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/connect/RadioCandidateRanker.kt:97`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/connect/RadioCandidateRanker.kt:107`
- **Preconditions:** —
- **Input:** two radios, or a headset and a radio
- **Expected output / state change:** a list to choose from
- **Prohibited:** connecting to the wrong device
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/connect/RadioConnectLogicTest.kt#radconlU02AutoDetectSelectsOnlyWhenExactlyOneCandidateMatches`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/connect/RadioConnectLogicTest.kt#radconlU01CandidateRankingKnownRadiosFirstThenSerialThenOther`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/gateway/RadioGatewayManagerTest.kt#radlnkU02_autoDetectPreselectsOnlyWhenExactlyOneCandidate`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (taking the first failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-015 — The background notice shows only while a radio is connected or connecting, and says what is true

- **Priority:** P2
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** `RadioServicePolicy` KDoc
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/service/RadioServicePolicy.kt:22`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/service/RadioServiceTracker.kt:33`
- **Preconditions:** —
- **Input:** switching the radio off, or a lost link
- **Expected output / state change:** the notice changes or goes
- **Prohibited:** a notice that says "connected" when it is not, or stopping what never ran
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/service/RadioServicePolicyTest.kt#radlnkU16_shouldServiceRunTrueOnlyForConnectedOrConnectingWhenEnabled`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/service/RadioServicePolicyTest.kt#radlnkU17_honestNotificationTitlesAndTextsReflectActualState`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/service/RadioServiceTrackerTest.kt#radwireU13_neverStopsAServiceThatWasNeverStarted`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/service/RadioServiceTrackerTest.kt#radwireU16_stopsExactlyOnceAfterRunning_andCanRestart`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (stopping what never ran failed one; running while off failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)
### RADIO-R-016 — A late or repeated answer while finding a radio never opens a link, and switching off closes it from every state

- **Priority:** P0
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** RAD plan §6
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/connect/RadioConnectStateMachine.kt:147`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/connect/RadioConnectStateMachine.kt:159`
- **Preconditions:** —
- **Input:** each of 10 states with each of 25 events, with and without a remembered radio
- **Expected output / state change:** the written table; a remembered radio is opened only by switching radio on or by "Try again"
- **Prohibited:** a link nobody asked for; a search that goes on after a radio was chosen
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/connect/RadioConnectTransitionTableTest.kt#everyStateAnswersEveryEventAsWrittenHere`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/connect/RadioConnectTransitionTableTest.kt#aRememberedRadioIsOpenedOnlyWhenThePersonTurnsRadioOnOrTriesAgain`
- **Category:** state machine
- **Status:** COVERED
- **Mutation:** CAUGHT (choosing another radio while connected failed two; searching on after a choice failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)
### RADIO-R-017 — A frame handed over while the radio link ends is refused at once, never left waiting

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ERROR-1193; ERROR-1194
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/KissTncDriver.kt:430`, `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/driver/KissTncDriver.kt:378`
- **Preconditions:** —
- **Input:** a send in the moment the link breaks; a send in the moment the driver is stopped
- **Expected output / state change:** "link down", so the caller keeps the message and sends it again
- **Prohibited:** a send that never answers; an old frame sent by itself after a reconnect
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/driver/KissTncDriverTest.kt#aFrameHandedOverWhileTheLinkGoesDownIsRefusedAtOnce`, `core/radio/src/jvmTest/kotlin/com/transfer/flash/core/radio/driver/KissTncDriverStopTest.kt#aFrameHandedOverWhileTheDriverStopsIsRefusedInsteadOfWaitingForEver`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (not looking at the state again after queueing left one waiting; emptying the queue only before the state changed failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### RADIO-R-018 — Bytes that arrive as a timed read gives up are there for the next read

- **Priority:** P1
- **Area / module:** radio / `:core:radio`
- **Source of the requirement:** ERROR-1193; ERROR-1194
- **Enforced at:** `core/radio/src/commonMain/kotlin/com/transfer/flash/core/radio/link/ReceiveWithin.kt:17`
- **Preconditions:** —
- **Input:** bytes in the very instant the time of a read runs out
- **Expected output / state change:** the next read returns them
- **Prohibited:** a damaged or missing frame
- **Failure conditions:** —
- **Boundaries:** nothing arrives: 0 after the time; the other side closes: the end of the link
- **Tests:** `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/sim/InMemoryLinkTest.kt#bytesThatArriveAsAReadTimesOutAreNotLost`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/sim/InMemoryLinkTest.kt#aReadWithNothingToReadGivesUpAfterItsTime`, `core/radio/src/commonTest/kotlin/com/transfer/flash/core/radio/sim/InMemoryLinkTest.kt#aReadEndsWhenTheOtherSideCloses`
- **Category:** concurrency, boundary
- **Status:** COVERED
- **Mutation:** CAUGHT (waiting with a cancelled receive lost them)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## SCRN — What the screens decide

### SCRN-R-001 — A chat is never shown as secure without encryption, and a trusted mark needs both encryption and verification

- **Priority:** P0
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashEncryptionIndicators.kt:76`
- **Preconditions:** —
- **Input:** an old "verified" flag on a chat without encryption
- **Expected output / state change:** no lock is shown
- **Prohibited:** inventing trust
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashEncryptionLogicTest.kt#no encryption wins over verification`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashEncryptionLogicTest.kt#badgeState covers every boolean combination`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (a lock without encryption failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-002 — Pairing can be confirmed only while a request waits for the answer

- **Priority:** P0
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashPairingFlow.kt:106`
- **Preconditions:** —
- **Input:** a tap after the request ran out or was answered
- **Expected output / state change:** nothing happens; the person can still go back
- **Prohibited:** accepting a request that has expired
- **Failure conditions:** —
- **Boundaries:** 30 s
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashPairingLogicTest.kt#confirm is denied outside the decision window`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashPairingLogicTest.kt#confirm is allowed only while a request awaits decision`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashPairingLogicTest.kt#countdown transitions to expired at zero or below`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (confirming at any time failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-003 — Before a link opens, the dialog names the address that really opens

- **Priority:** P0
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** ERROR-1106
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashLinkConfirmMath.kt:52`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashLinkConfirmMath.kt:53`
- **Preconditions:** —
- **Input:** a link that hides its real address behind @ or a backslash, or uses look-alike letters
- **Expected output / state change:** the real address, with a warning for look-alikes
- **Prohibited:** showing one site and opening another
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashLinkConfirmMathTest.kt#a backslash before the at sign cannot hide the real host`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashLinkConfirmMathTest.kt#builds link confirmation with normalized uri scheme host and punycode warning for IDN`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (showing the raw link failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-004 — A file that is not complete is never opened or played, except a video whose first part is confirmed ready

- **Priority:** P0
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** TGFIX findings 1 and 9
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashFileTapAction.kt:49`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashFileTapAction.kt:53`
- **Preconditions:** —
- **Input:** a tap on a file that is arriving, was cancelled or is not here
- **Expected output / state change:** it says how far it is, or offers to accept or continue
- **Prohibited:** a player opening an empty file
- **Failure conditions:** —
- **Boundaries:** the sender can open its own file while it is sent
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashFileTapActionTest.kt#an in-progress video opens only when the host confirms a progressive source`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashFileTapActionTest.kt#a cancelled receive is never reopened even with a partial path`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashFileTapActionTest.kt#a file with no local copy is never handed to a viewer`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashFileTapActionTest.kt#an offer that is not downloaded is accepted, not opened`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashFileTapActionTest.kt#failed and paused cards resume`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (playing too early failed one; opening a cancelled file failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-005 — "Delete for everyone" appears only on the person's own messages

- **Priority:** P0
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageContextMenu.kt:567`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageContextMenu.kt:606`
- **Preconditions:** —
- **Input:** the menu of someone else's message
- **Expected output / state change:** only "Delete", which removes it here
- **Prohibited:** offering to delete another person's message everywhere
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/jvmTest/kotlin/com/transfer/flash/ui/chat/FlashMessageMenuTest.kt#delete for everyone is never on someone else's message, even when the caller offers it`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashMessageContextMenuLogicTest.kt#deleteForEveryoneIsVisibleOnlyForOwnMessages`
- **Category:** permission
- **Status:** COVERED
- **Mutation:** CAUGHT (offering it on every message failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-006 — A sent message shows once: the instant copy goes when its own saved message arrives

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashOptimisticEchoMath.kt:41`
- **Preconditions:** —
- **Input:** the same text sent twice, or received from the other person
- **Expected output / state change:** each copy is replaced by its own message, in order
- **Prohibited:** a message that shows twice or disappears
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashOptimisticEchoMathTest.kt#a row that already existed when the echo was created never retires it`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashOptimisticEchoMathTest.kt#two echoes of the same text are retired one row at a time`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashOptimisticEchoMathTest.kt#an incoming message with the same text never retires the echo`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (matching an older message failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-007 — Sending scrolls to the new message; new messages from others never move someone who is reading

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** review F1
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageList.kt:858`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageList.kt:859`
- **Preconditions:** —
- **Input:** messages arriving while the person is scrolled up
- **Expected output / state change:** the place stays, and a counter shows how many are new
- **Prohibited:** jumping back after sending, or losing the place
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashChatScrollLogicTest.kt#a restart during the scroll to a sent message finishes it instead of restoring the old anchor`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashChatScrollLogicTest.kt#without a pending scroll the reading anchor is restored or left alone`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashChatScrollLogicTest.kt#peer arrival while scrolled up increments unseen counter`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashChatPagingAndAnchorTest.kt#batch of 30 incoming peer messages while scrolled up keeps anchor and counts all arrivals`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (going back to the old place failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-008 — "Delivered to 2 of 3" shows only when both numbers are known and possible

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashMessageBubble.kt:1678`
- **Preconditions:** —
- **Input:** missing or impossible numbers
- **Expected output / state change:** nothing is shown
- **Prohibited:** "4/3", or a guess
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashDeliveryStatusLogicTest.kt#group delivery label and accessibility text require a valid aggregate`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (showing 4 of 3 failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-009 — Files wait in the message box once each, up to 10, and one that cannot be forwarded is pointed out

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashAttachmentStagingTray.kt:70`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashShareTargetSheet.kt:162`
- **Preconditions:** —
- **Input:** the same photo picked twice, an eleventh file, or a file not downloaded yet
- **Expected output / state change:** one copy; the limit is named; the missing file is named
- **Prohibited:** sending a file twice, or leaving one out in silence
- **Failure conditions:** —
- **Boundaries:** 10
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashStagingMathTest.kt#picking the same photo again stages a single transfer`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashStagingMathTest.kt#appendUpToLimit enforces MAX_STAGED_ATTACHMENTS cap`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/chat/FlashShareTargetMathTest.kt#hasUnforwardableAttachments flags undownloaded attachments`
- **Category:** boundary
- **Status:** COVERED
- **Mutation:** CAUGHT (the same photo twice failed one; leaving a file out in silence failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-010 — In the company hub, a call button works only for someone on the same network who may ring, and never for oneself

- **Priority:** P0
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/hub/FlashHubMath.kt:433`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/hub/FlashHubMath.kt:434`
- **Preconditions:** —
- **Input:** a stranger, or a colleague who is not nearby
- **Expected output / state change:** no call; messages stay possible where allowed
- **Prohibited:** ringing a device that never accepted this one
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSituationsTest.kt#anUnverifiedUnpairedPersonOnTheLanIsNeverRung`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSituationsTest.kt#theHostGateAlwaysWins`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSituationsTest.kt#yourOwnRowNeverMessagesOrCallsYou`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSituationsTest.kt#hubOfflineVerifiedColleagueOnTheLanCanBeCalledAndMessaged`
- **Category:** permission
- **Status:** COVERED
- **Mutation:** CAUGHT (ringing a stranger failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-011 — An error is told in plain words; a technical text is replaced by a general sentence

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/hub/FlashHubMath.kt:372`
- **Preconditions:** —
- **Input:** an exception text from below
- **Expected output / state change:** a sentence that says what to do
- **Prohibited:** class names or codes on the screen
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSituationsTest.kt#technicalFailureTextNeverReachesThePerson`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSituationsTest.kt#anUnknownErrorWithPlainTextIsShownVerbatim`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSituationsTest.kt#aStructuredDomainFailureBecomesTheGenericSentenceNotItsCode`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubMathTest.kt#messageOutcomeHidesTechnicalErrors`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (showing the raw text failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-012 — The company status never sounds better than it is: a changed identity or an expired permission shows at once

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashHubStatusMath.kt:358`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashHubStatusMath.kt:371`
- **Preconditions:** —
- **Input:** a different identity, a wrong clock, or a permission that ran out
- **Expected output / state change:** its own sentence, and a warning in the last 3 days
- **Prohibited:** "trusted" while colleagues are not
- **Failure conditions:** —
- **Boundaries:** 3 days
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/settings/FlashHubStatusMathTest.kt#ORGT_U61_orgTrustState_identityMismatch_and_banner`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/settings/FlashHubStatusMathTest.kt#ORGT_U24_orgTrustState_maps_all_lease_and_clock_scenarios`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/settings/FlashHubStatusMathTest.kt#leavingTheOrganisationIsReportedHonestly`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/settings/FlashHubStatusMathTest.kt#theContentDisclosureSaysTheHubCanRead`
- **Category:** security
- **Status:** COVERED
- **Mutation:** CAUGHT (hiding a changed identity failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-013 — Tapping a hub button twice sends one request

- **Priority:** P2
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/hub/FlashHubScreen.kt:866`
- **Preconditions:** —
- **Input:** a double tap
- **Expected output / state change:** the second tap does nothing until the first is finished, also after an error
- **Prohibited:** two requests, or a button that stays blocked
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSingleFlightTest.kt#theFirstTapStartsAndASecondWhileBusyIsRefused`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/hub/FlashHubSingleFlightTest.kt#aThrowingRequestStillReleasesThroughTryFinally`
- **Category:** concurrency
- **Status:** COVERED
- **Mutation:** CAUGHT (two requests failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-014 — Going back always ends at the chat list, and a broken destination is never opened

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** AGENTS.md, "Design a complete experience"
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/navigation/FlashNavigation.kt:221`, `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/navigation/FlashNavigation.kt:189`
- **Preconditions:** —
- **Input:** back on the first screen, or a chat without an id
- **Expected output / state change:** the app closes from the chat list; the broken one is ignored
- **Prohibited:** an empty screen
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/navigation/FlashNavigationLogicTest.kt#popped never removes the root`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/navigation/FlashNavigationLogicTest.kt#navigate with invalid Conversation entry is rejected`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/navigation/FlashNavigationLogicTest.kt#back falls through a non-home tab to Chats before giving up`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/navigation/FlashNavigationLogicTest.kt#stack depth is capped while the root is preserved`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (removing the last screen failed one; opening a broken one failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

### SCRN-R-015 — Every setting is on its page, can be found by search, does what its name says, and is known to Reset

- **Priority:** P1
- **Area / module:** screens / `:ui:chat`
- **Source of the requirement:** ADR-409; `docs/ui/settings-map.md`
- **Enforced at:** `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashSettingsScreen.kt:512`
- **Preconditions:** —
- **Input:** each setting in each app
- **Expected output / state change:** drawn once, on the right page, calling its own action
- **Prohibited:** a setting lost in a redesign, or missed by Reset
- **Failure conditions:** —
- **Boundaries:** —
- **Tests:** `ui/chat/src/jvmTest/kotlin/com/transfer/flash/ui/settings/FlashSettingsPagesTest.kt#no setting is lost and each one is on its own page`, `ui/chat/src/jvmTest/kotlin/com/transfer/flash/ui/settings/FlashSettingsPagesTest.kt#using a setting calls the action it is named after`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/settings/FlashSettingsSearchResetTest.kt#a fresh model is at defaults and each preference change leaves defaults`, `ui/chat/src/commonTest/kotlin/com/transfer/flash/ui/settings/FlashSettingsSearchResetTest.kt#every setting can be found by its title and by each of its other names`
- **Category:** unit
- **Status:** COVERED
- **Mutation:** CAUGHT (forgetting one in Reset failed one)
- **Last verified:** 2026-12-31, PASS (host tests, Linux)

---

## Review findings 2026-12-10 (rules with no test yet)

These rules come from the multi-tenant review of 2026-12-10. The reviewer read the code paths; nobody has run a reproduction. Each is NONE until a test reproduces it (plan §7 rule: a regression test must fail before the fix).

### MTEN-R-014 — A backup must not open organisations without the master key: the delegate keys, listing key and hub sealing keys in the data archive must be sealed, or the docs must not promise it

- **Priority:** P0
- **Area / module:** master / ops `tools/master-test-server`
- **Source of the requirement:** ADR-401 (backups); review finding J1
- **Enforced at:** `tools/master-test-server/backup.sh:50`, `tools/master-test-server/backup.sh:51`, `tools/master-test-server/restore-drill.sh:40`
- **Preconditions:** a master with organisations
- **Input:** take a backup; read `data.tar.gz.enc` without `master.kek`
- **Expected output / state change:** `./master.kek` is excluded; `data.tar.gz.enc` is encrypted with AES-256-CBC + PBKDF2 (600,000 iter) using `master.kek` on fd 3 (`chmod 600`); `restore-drill.sh` refuses plaintext `data.tar.gz` or exposed key files
- **Prohibited:** a stolen backup equal to a stolen server
- **Failure conditions:** `restore-drill.sh` fails if `data.tar.gz` exists or `data.tar.gz.enc` is plaintext gzip
- **Boundaries:** each key file in the data directory (`*.pk8`, `data.key`, `join-links.key`)
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterBackupScriptContractTest.kt#backupScriptExcludesMasterKekAndEncryptsDataArchiveWithPbkdf2`, `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterBackupScriptContractTest.kt#restoreDrillRefusesPlaintextDataTarGzOrExposedKeysAndDecryptsWithMasterKek`, `TEST-BACKLOG:MTEN-13`
- **Category:** contract, resilience, security
- **Status:** COVERED
- **Note:** finding J1 fixed in `backup.sh`/`restore-drill.sh` on `dev` (`d1350707`) and live-drilled on `myserver` (`backups/20261212T095102Z` -> `DRILL PASSED`); guarded on host by `MasterBackupScriptContractTest` (added 2026-12-13).
- **Mutation:** CAUGHT (removing `--exclude=./master.kek` from `tools/master-test-server/backup.sh` failed 1/2 in `MasterBackupScriptContractTest`)
- **Last verified:** 2026-12-13, PASS (`:server:master:test` 158/0/0)

### MTEN-R-015 — Provisioning never adopts an existing tenant database, data directory or hub key: a reused organisation id after a master restore is refused

- **Priority:** P1
- **Area / module:** master / `:server:master`
- **Source of the requirement:** ADR-394 (tenant databases); review finding 3
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/TenantDatabases.kt:70`, `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgProvisioner.kt:188`, `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgProvisioner.kt:198`
- **Preconditions:** a restored, older `flash_master` whose id sequence is behind
- **Input:** create an organisation
- **Expected output / state change:** refused at `DIR` (non-empty directory) or `ROLE_DB` (`requireAbsent` refuses pre-existing role/database) without touching existing files or database
- **Prohibited:** silently taking over an old organisation's data (cross-tenant exposure)
- **Failure conditions:** provisioning stops at `DIR` or `ROLE_DB` with a clear reason
- **Boundaries:** the first id after a restore; crash-retry after secrets row was inserted still succeeds
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgProvisionerTest.kt#createRefusesPreExistingNonEmptyDirectoryAndTouchesNothing`, `server/master/src/test/kotlin/com/transfer/flash/server/master/OrgProvisionerTest.kt#createRefusesPreExistingRoleOrDatabaseFromAnotherMaster`
- **Category:** integration, security
- **Status:** COVERED
- **Note:** fixed and tested on `dev` (`d1350707`, finding #3) and verified locally on `feature/test-infrastructure`.
- **Mutation:** not run
- **Last verified:** 2026-12-13, PASS (`:server:master:test` 158/0/0)

### MTEN-R-016 — Changing an admin's email to an address another admin of the same organisation already holds is refused without removing that admin's console-email entry

- **Priority:** P1
- **Area / module:** master / `:server:master`
- **Source of the requirement:** D-11 (email sign-in); review finding 4
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgAdmins.kt:81`, `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgAdmins.kt:89`
- **Preconditions:** admins A and B in one organisation
- **Input:** operator changes A's email to B's address
- **Expected output / state change:** refused as taken (409); B's `master_console_logins` entry stays intact so B still signs in at `/console`
- **Prohibited:** breaking another admin's sign-in; letting another organisation take the address
- **Failure conditions:** refused
- **Boundaries:** same organisation vs another
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/MasterConsoleWebTest.kt#changingAnAdminsEmailToAnotherAdminInTheSameOrgKeepsTheirReservation`
- **Category:** integration
- **Status:** COVERED
- **Note:** fixed and tested on `dev` (`d1350707`, finding #4) and verified locally on `feature/test-infrastructure`.
- **Mutation:** not run
- **Last verified:** 2026-12-13, PASS (`:server:master:test` 158/0/0)

### MTEN-R-017 — A delegation renewal uses the organisation's current device limit, never a copy read before an operator change

- **Priority:** P1
- **Area / module:** master / `:server:master`
- **Source of the requirement:** ADR-396 (renewal); review finding 5
- **Enforced at:** `server/master/src/main/kotlin/com/transfer/flash/server/master/DelegationRenewer.kt:49`, `server/master/src/main/kotlin/com/transfer/flash/server/master/OrgDelegations.kt:50`
- **Preconditions:** an organisation due for renewal
- **Input:** operator changes the device limit while the daily run is in progress
- **Expected output / state change:** `renew` passes `maxDevices = null` and `OrgDelegations.issue` reads current `max_devices` inside the write lock, so the renewed delegation carries the new limit
- **Prohibited:** re-issuing the old limit
- **Failure conditions:** renewal re-reads the row inside `db.immediate`
- **Boundaries:** a change during the loop
- **Tests:** `server/master/src/test/kotlin/com/transfer/flash/server/master/DelegationRenewerTest.kt#renewUsesTheCurrentMaxDevicesEvenWhenGivenAStaleOrgSnapshot`
- **Category:** concurrency
- **Status:** COVERED
- **Note:** fixed and tested on `dev` (`d1350707`, finding #5) and verified locally on `feature/test-infrastructure`.
- **Mutation:** not run
- **Last verified:** 2026-12-13, PASS (`:server:master:test` 158/0/0)

### OJR-R-014 — Join-request poll and cancel cannot be multiplied by random ids into a hub-wide load, and a poll never takes the hub's write lock

- **Priority:** P1
- **Area / module:** org join / `:server:identity`
- **Source of the requirement:** D-6 (join requests); review finding 1
- **Enforced at:** `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRoutes.kt:92`, `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRoutes.kt:105`, `server/identity/src/main/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequests.kt:175`
- **Preconditions:** a hub with join requests open
- **Input:** many polls with random request ids
- **Expected output / state change:** bounded by a per-address limit (`orgJoinPollIp`) across distinct ids; `poll` uses `db.withConnection` (no advisory write lock); real applicants unaffected
- **Prohibited:** an unauthenticated caller stalling hub writes or exhausting the limiter table
- **Failure conditions:** 429
- **Boundaries:** limiter table full; DELETE shares per-IP budget while having its own per-id budget
- **Tests:** `server/src/test/kotlin/com/transfer/flash/server/e2e/OrgJoinRoutesTest.kt#pollingAndCancelAreLimitedPerAddressAcrossDistinctIds`, `server/identity/src/test/kotlin/com/transfer/flash/server/orgjoin/OrgJoinRequestsTest.kt#pollDoesNotTakeTheAdvisoryWriteLock`
- **Category:** security, resilience
- **Status:** COVERED
- **Note:** fixed and tested on `dev` (`d1350707`, finding #1) and verified locally on `feature/test-infrastructure`.
- **Mutation:** not run
- **Last verified:** 2026-12-13, PASS (`:server:identity:test` 73/0/0; `:server:test --tests *OrgJoinRoutesTest*` 12/0/0)

### LOGO-R-005 — A logo's decoded size is bounded, not only its file size and side length, so one upload cannot exhaust the master's memory

- **Priority:** P1
- **Area / module:** logos / `:server:admin`
- **Source of the requirement:** ADR-398 (logos); review finding 2
- **Enforced at:** `server/admin/src/main/kotlin/com/transfer/flash/server/admin/LogoImage.kt:27`, `server/admin/src/main/kotlin/com/transfer/flash/server/admin/LogoImage.kt:80`
- **Preconditions:** a master running every tenant in one JVM
- **Input:** a 4096×4096 16-bit PNG under 1 MiB; two at once
- **Expected output / state change:** centred square is cropped and subsampled before inflating pixels (at most 1024×1024 raster, `MAX_CONCURRENT_DECODES = 1`), normalizing to 256×256 PNG within bounded memory
- **Prohibited:** one organisation crashing every organisation (OOM exit)
- **Failure conditions:** > 4096 px refused with the logo sentence
- **Boundaries:** exactly 4096 px; 8 vs 16 bits; subsampling factor 1/2/4
- **Tests:** `server/admin/src/test/kotlin/com/transfer/flash/server/admin/LogoImageTest.kt#a4096Square16BitRgbaPngIsSubsampledAndNormalizedWithoutHighMemory`
- **Category:** security, performance
- **Status:** COVERED
- **Note:** fixed and tested on `dev` (`d1350707`, finding #2) and verified locally on `feature/test-infrastructure`.
- **Mutation:** not run
- **Last verified:** 2026-12-13, PASS (`:server:admin:test` 223/0/0)

### OJR-R-015 — A request the hub reports ENROLLED while this device has no credentials finishes as ENROLL_LOST (not Expired)

- **Priority:** P1
- **Area / module:** org join / `:core:enterprise`
- **Source of the requirement:** OJR plan; review finding 8; owner answer A-4 (2026-12-30)
- **Enforced at:** `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/orgs/OrgJoinFlow.kt:358`
- **Preconditions:** a waiting request; the app lost the enrol answer
- **Input:** poll answers ENROLLED
- **Expected output / state change:** `OrgJoinState.Failed(OrgJoinFailure.ENROLL_LOST, null)`, clears pending request, no `Expired` notification
- **Prohibited:** misleadingly telling the person the request expired
- **Failure conditions:** —
- **Boundaries:** credentials present → Enrolled
- **Tests:** `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/orgs/OrgJoinFlowTest.kt#aLostEnrolmentAnswerFinishesAsEnrollLostInsteadOfExpired`, `core/enterprise/src/sharedTest/kotlin/com/transfer/flash/core/enterprise/orgs/OrgJoinFlowTest.kt#theEndingsClearTheRequestAndNotifyWhenThePersonMustKnow`
- **Category:** state-machine
- **Status:** COVERED
- **Note:** the message asks the person to have their administrator remove this device and accept it again. Changed from `Expired` in `d1350707`; the owner confirmed it (A-4).
- **Mutation:** CAUGHT (ending as `Expired` again failed 2/19 in `OrgJoinFlowTest`)
- **Last verified:** 2026-12-30, PASS (`:core:enterprise:jvmTest` 393/0/0)

---

## Ambiguities

Where the code, the docs and the tests disagreed. The owner answered all four on 2026-12-30 (plan decision T-5). **None is open.**
A new one goes here with its evidence and a question; until it is answered, today's behaviour stays and any test that pins it is
named `_characterised`: it records what happens, not what is required.

| Id | Question | Owner's answer | Done in |
|---|---|---|---|
| A-1 (XFER-R-012) | `canRetry` was true for a finished direct transfer. Is that meant? | No. A finished transfer cannot be retried. | `FlashTransfer.canRetry`. No screen offered it, so nothing visible changes. Queued, Active and Paused direct rows still report true: they were not part of the answer, and callers ask only about Failed rows. |
| A-2 (HUB-R-013) | The device API answered a fourth pin with 409, the console with 400. Which? | 409, as `docs/protocol.md` says. | The three console routes. The console page now reads the error code before the status, because an edit that lost a race is a 409 too. |
| A-3 (HUB-R-007) | An encoded `?` or `#` in a path became a plain character. Keep, refuse or re-encode? | Refuse. | `CanonicalPath.of`. Ids and user names cannot contain either character, so no valid address is refused. |
| A-4 (OJR-R-015) | The hub says this device was accepted, but the device never got its credentials. Ended as "expired" or as "lost"? | Keep "lost": tell the person to ask their administrator to remove the device and accept it again. | No change; it already did this. |
