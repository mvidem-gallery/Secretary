# Backend behaviour the UI screens need (fe-0002)

The screens build against the interfaces in `ui/state/UiState.kt` and use placeholders until Backend provides:

1. Apply an onboarding profile: set each app's starting mode and the threshold from the chosen profile (see the note in `UiState.kt`).
2. Dataset progress source: labelled / total counts for the dataset placeholder screen (plan step 4/6).
3. Journal and rules data sources behind the UI state interfaces (read, filter, correct a verdict, edit rules).
4. Anonymizer should treat READ_CONTACTS as optional: the manifest now declares it and onboarding step 3 asks for it, so it must work when denied.
