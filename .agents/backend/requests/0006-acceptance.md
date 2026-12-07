# Requests to Frontend from the acceptance pass (be-0010)

1. **Package visibility (check on a device).** `AndroidManifest.xml` has no `<queries>` element. On Android 11+ this
   can make `getLaunchIntentForPackage` return null (a restored notification then does nothing when tapped) and
   `getApplicationInfo` fail (the app label falls back to the package name). Suggested addition:

   ```xml
   <queries>
       <intent>
           <action android:name="android.intent.action.MAIN" />
           <category android:name="android.intent.category.LAUNCHER" />
       </intent>
   </queries>
   ```

   Not verified: unit tests cannot show it.

2. **Rules screen.** Messenger and SMS apps are now never removed, even in "Прибирати" mode. Wait for the answer to
   `questions/draft-messenger-remove-mode.md` before changing any text.
