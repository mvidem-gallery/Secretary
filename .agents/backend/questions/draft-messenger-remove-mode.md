# Should "Прибирати" mode be able to remove a messenger or SMS app?

Status: open

Spec 5.2 (rule 5) and 8.4 let the user put any app in "Прибирати". Spec 15 says codes, calls and messengers are never
removed, and the acceptance task asks for that whatever the rules say.

Current behaviour (change be-0010): messengers and SMS apps are never removed, even in "Прибирати" mode and even for
an obvious promotion (for example a shop's SMS or a Viber advertisement). Quiet hours can still snooze them.

Need: confirm this, or let the user's explicit app mode win.

- Keep as is: nothing to change in Backend; the Rules screen should say that "Прибирати" has no effect on these apps.
- Let "Прибирати" win: Backend lets an explicit per-app "Прибирати" remove messenger and SMS notifications. Calls and
  confirmation codes stay protected.
