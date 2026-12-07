# Allow plain http:// for a server on the local network?

Status: answered (QUESTION-0003: MagicDNS names only; done in fe-0008)

Backend's request 0003 says a plain `http://` server URL needs `android:usesCleartextTraffic="true"` or a
`networkSecurityConfig` for the user's host. I did not touch the manifest: it weakens transport security, so it is a
human decision.

- If yes (cleartext only for private/local hosts): add a `networkSecurityConfig` limited to the hosts you name.
- If no: users must run the server behind `https://`; the settings screen needs no change.
- Until answered, `https://` servers work and `http://` ones fail the connection check with "Не вдалося підключитися".
