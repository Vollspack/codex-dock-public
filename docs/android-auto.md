# Android Auto prototype

Feature baseline: app 0.1.22 / broker 0.1.13.

This integration is part of the same Android phone app. It is not a separate head-unit APK or an Android Automotive OS application. It reuses the broker protocol, pairing, and TLS device identity. The phone must reach the broker over Wi-Fi or an existing VPN. Internet port forwarding is not required.

## Two ways to connect

1. Open the desired session on the phone, then use the Android Auto section of settings to activate that session for the car. Allow notifications. A visible foreground service keeps exactly that session subscribed. Completed responses appear as MessagingStyle notifications that Android Auto can read aloud and answer by voice. A confirmed notification voice reply is sent directly, as in messaging apps. Stop the service through its persistent notification or settings. It does not start at boot or restart after process loss.
2. The CarAppService template view uses the MESSAGING category and Car API 7 or later. It shows up to ten loaded sessions and the five most recent user/Codex messages from the selected session. Voice input has a separate draft confirmation step. Responses update on completion; there is no automatically scrolling live console. Tool output is not read as a Codex voice response. Long messages are marked as truncated. The full console remains on the phone.

Short, complete approval commands can be reviewed, allowed, or rejected in the template view, including while the host reports a driving state. Long commands and file changes must be reviewed on the phone. General questions require the phone while parked. Nothing is approved automatically. There is no application-level parked-only gate; host restrictions are not bypassed. Actual availability in driving mode remains unverified. Only interact when safe and permitted.

The separate car connection does not silently follow later phone session changes. Activate the desired session again or select it in the car. When the car host is connected, the settings stop control stops only the additional background service; the host owns its connection until the car session ends. Removing pairing also stops the car connection.

## Installation requirements and current limits

Messaging notifications and Car App Library templates have different installation requirements. Android Auto's developer option for unknown sources applies to messaging notifications, but not to the Car App Library template view. Templates on a real vehicle require a trusted installation route, such as Google Play Internal App Sharing or an internal test track. A private test channel does not by itself guarantee that an AI chat qualifies for a supported app category.

The manifest declares notification and template support, MESSAGING, and `minCarApiLevel` 7. A visible launcher entry or messaging screen does not prove that session templates work. The settings control starts the background connection; it does not establish template compatibility. No installer identity is forged and host validation remains enabled.

References:

- [Android Auto testing](https://developer.android.com/training/cars/testing)
- [Templated messaging](https://developer.android.com/training/cars/communication/templated-messaging)
- [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu)

## Acceptance testing

Builds, JVM tests, and Android lint check code and manifest structure. They do not establish complete Desktop Head Unit or real-vehicle template compatibility. Session selection, voice input, and approvals in the template view still need device acceptance testing.

With an Android phone connected, enable Android Auto developer mode, start its head-unit server, install the Desktop Head Unit from the SDK tools, run `adb forward tcp:5277 tcp:5277`, and start the DHU. Use the DHU rather than an Automotive emulator for this projected-app test.

Check:

- Session selection and the last five messages; changing sessions clears old content.
- Review a dictated draft, send it, and read the response aloud; no duplicate sends after connection loss between sending and acknowledgement.
- Stale notifications cannot send after a session change or process restart.
- Rejection and short-command approval while parked and in a simulated driving state, including host restrictions.
- Two surfaces displaying the same session can complete an approval only once.
- Broker disconnection and reconnection do not replay write actions.
- Denied notification permission, service stop, and pairing removal.
- The phone attachment control works with the keyboard open, multiline text, and an active response; attachments stay assigned to their original thread.

Screenshot protection remains disabled pending complete device acceptance.

## Background logo

The ListTemplate, ConversationItem, and MessageTemplate APIs do not provide arbitrary background images or free positioning; the host renders the layout. Therefore the template view does not include the phone's background logo. The phone app positions its logo near the bottom of the overview and near the top of a session.

Reference: [Customize an Android for Cars app](https://developer.android.com/design/ui/cars/guides/foundations/customize-app).
