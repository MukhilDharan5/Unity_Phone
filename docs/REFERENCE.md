# Implementation references and independence

Fossify Phone was cloned into the separate, ignored `.reference/FossifyPhone` directory for behavior/API study. Reviewed revision: `25804aa81061868c0f5d5b4ad4eefc544507380c`. It is not a Gradle module, dependency, project foundation, packaged asset, or part of delivery source archives.

The review covered its manifest, in-call service lifecycle, high/low importance call presentation, call-state callbacks, capability/parent/conference behavior, legacy audio routes, contact/avatar resolution, contact/history screens and permission declarations. The review established the platform responsibilities and edge cases, not a source-code template. No Fossify code, layouts, icons, resources, EventBus architecture, namespaced implementation or GPL dependency were copied into Unity Phone.

The new project was written independently around Kotlin, Compose, StateFlow and official Android contracts. Its source has its own repository, DTO, policy, AIDL and UI structure. No project-source license was assigned. Dependency metadata is recorded separately and still requires normal distribution review.

Primary platform references:

- [Default phone application and emergency behavior](https://developer.android.com/develop/connectivity/telecom/dialer-app)
- [InCallService lifecycle, role requirements, ringing and endpoint callbacks](https://developer.android.com/reference/android/telecom/InCallService)
- [Call capability and conference APIs](https://developer.android.com/reference/android/telecom/Call)
- [CallStyle notifications](https://developer.android.com/develop/ui/views/notifications/call-style)
- [AOSP CallStyle posting contract](https://android.googlesource.com/platform/frameworks/base/+/fb3a4c2bd380/services/core/java/com/android/server/notification/NotificationManagerService.java) (a non-FGS CallStyle alert needs a full-screen intent; also verified by the API 36 emulator run)
- [Full-screen intent restrictions](https://source.android.com/docs/core/permissions/fsi-limits)
- [Background activity launch security](https://developer.android.com/guide/components/activities/secure-bal)
- [Contacts Provider, account aggregation and native editors](https://developer.android.com/identity/providers/contacts-provider)
- [Aggregation exceptions](https://developer.android.com/reference/android/provider/ContactsContract.AggregationExceptions)
- [CallLog provider](https://developer.android.com/reference/android/provider/CallLog.Calls)
- [Signature/knownSigner permissions on Android 12+](https://developer.android.com/guide/topics/permissions/defining)
- [AIDL](https://developer.android.com/develop/background-work/services/aidl)
- [Compose BOM](https://developer.android.com/develop/ui/compose/bom)

Existing companion inspection covered `CallControl`, `UnityInCallService`, `CompanionService`, feature opt-in, protocol response envelopes, notification listener integration, certificate-pinned paired-computer transport and encrypted credential storage. Public signer digests were taken from its `signing` directory. The new adapter reuses its existing `call_control` commands/events rather than creating another pairing or network layer. Linux's existing consumer recognizes the translated state/command schema; no Linux source was changed.
