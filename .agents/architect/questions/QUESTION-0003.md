# QUESTION-0003: Allow plain http:// to the server over Tailscale?
Status: answered
From: frontend (.agents/frontend/questions/draft-cleartext-http.md on feat/server-settings)
Prompt: 0001

`03-server.md` step 8 has the app connect to `http://<tailscale-ip>:8080` (traffic is encrypted by WireGuard inside
the tunnel). Android blocks cleartext HTTP by default, so that URL fails today; `https://` (Caddy) works.
A network security config cannot allow an IP range (Tailscale uses 100.64.0.0/10), only named hosts.

Under each answer:
- MagicDNS (recommended): allow cleartext only for `*.ts.net` hosts; the user enters `http://<machine>.<tailnet>.ts.net:8080`.
- Any host: `usesCleartextTraffic=true` app-wide (simplest, weakest: a mistyped public http URL would send the token in clear).
- HTTPS only: no change; run the server behind Caddy.

## Answer (human, 2026-12-07)
MagicDNS: cleartext allowed only for `*.ts.net` hosts; every other http:// stays blocked.
