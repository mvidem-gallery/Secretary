# Corrections

Writer: frontend only.

## C-0001: backend says "Лишено" counts removed + snoozed
Kind: request
Owner: backend
Target: .agents/backend/requests/0005-home.md and the KDoc on `DailyCounters` in app/src/main/java/com/notifilter/data/repo/DailyCounters.kt
Status: open
What is wrong / what is true: both say "Лишено" = removed + snoozed. "Лишено" means kept: spec section 8.2 lists it as a card beside "Прибрано" (removed) and "Відкладено" (snoozed). Home shows `DayCounts.kept`. Only the note and comment are wrong; the counting code needs no change.
