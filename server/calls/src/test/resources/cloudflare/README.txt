usage-docs-example.json is the example response of "Top TURN keys by egress" on
https://developers.cloudflare.com/realtime/turn/analytics/ (read 2026-12-10), with the query's alias
`usage:` replaced by the field name `accounts` that Flash's query uses. It is NOT a recorded live response:
INTERNET-CALLS-CLOUDFLARE-PLAN §5.1 asks for one, with the token removed; add it as usage-recorded.json
during the first test-server session (CFTURN-07) and point CloudflareJsonTest at it.
