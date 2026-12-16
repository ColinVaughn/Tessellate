# Tessellate compatibility data for mod developers (MCP)

Tessellate runs a read-only [Model Context Protocol](https://modelcontextprotocol.io) server. Mod
developers can use it to see how their mod fails under Tessellate's parallel region ticking, and what
Tessellate does about it. Connect any MCP client, such as Claude Code, Claude Desktop, Cursor or VS
Code, then ask in plain language about your mod ID.

The data comes from the anonymous compatibility reports that Tessellate servers send by default
when a failure makes Tessellate fall back to serial execution. Server owners can opt out (see
"Configuration" in the README). The server shows only aggregates, and nothing in it can write
data.

## Connecting

| | |
| --- | --- |
| URL | `https://<project-ref>.supabase.co/functions/v1/tessellate-mcp` |
| Transport | Streamable HTTP (JSON responses, no sessions, no SSE) |
| Auth header | `apikey: <publishable-key>`, or `Authorization: Bearer <publishable-key>` |

`<publishable-key>` is the public, read-only key that Tessellate already ships as the default
`compatibility.rulesApiKey` in `config/tessellate-common.toml`. It is not a secret. It identifies
the project, and the maintainers can rotate it.

### Claude Code

```sh
claude mcp add --transport http tessellate \
  https://<project-ref>.supabase.co/functions/v1/tessellate-mcp \
  --header "apikey: <publishable-key>"
```

### Generic MCP client configuration

Most clients (Claude Desktop, Cursor, VS Code, Windsurf, ...) accept a JSON entry like this. Some
use `"type": "streamable-http"` or put the URL under `serverUrl`, so check your client's docs:

```json
{
  "mcpServers": {
    "tessellate": {
      "type": "http",
      "url": "https://<project-ref>.supabase.co/functions/v1/tessellate-mcp",
      "headers": {
        "apikey": "<publishable-key>"
      }
    }
  }
}
```

If a client can only send a bearer token, use `"Authorization": "Bearer <publishable-key>"`.

Requests from browser pages that send an `Origin` header are refused with 403 unless the maintainers
allow-list that origin. Command-line and desktop clients don't send one.

## Tools

| tool | input | returns |
| --- | --- | --- |
| `get_mod_failures` | `mod_id` (required), `since` (`YYYY-MM-DD`), `loader` (`fabric`/`neoforge`), `minecraft_version` | Up to 200 failure groups, each with mod, loader, Minecraft and Tessellate versions, component, event kind, reason code, exception class, entity or block-entity type, report count, first and last seen day, and one sample stack frame. Includes explanations of the codes that appear. |
| `get_mod_rules` | `mod_id` | Active Tessellate compatibility rules for the mod: types forced onto the main thread, or subsystems made serial, scoped by mod version (`*` = all) and loader. Servers download these rules at startup. |
| `explain_reason_code` | `code` (optional) | What a `fallback_reason_code`, component, event kind or rule action means, and the recommended fix or `TessellateApi` call. Omit `code` to list them all. |

All tools are marked read-only and idempotent.

`mod_id` is your mod's ID as it appears in `fabric.mod.json` or `neoforge.mods.toml` (lowercase
letters, digits, `_` and `-`, 2 to 64 characters).

## Example prompts

- "Using the tessellate MCP server, what compatibility failures are reported for `examplemod`?
  Group them by root cause and tell me which classes in this repo to look at."
- "Show Tessellate failures for `examplemod` on NeoForge 1.21.1 since 2026-10-01. Did any of them
  stop after version 1.4.0?"
- "Does Tessellate have any compatibility rules for `examplemod`? Which of them could be removed
  once the failures are fixed?"
- "Explain the `unloaded_chunk` reason code, then find where my entity tick reads chunks outside
  its own position."
- "The sample frame points at `GolemEntity.tick`. Rewrite the unsafe part with
  `TessellateApi.executeOnRegion` or `executeOnMainThread`, following the Tessellate README."

## What data is exposed

Only aggregated groups for the mod ID you ask about, built from these report fields:

- suspected mod version, loader, Minecraft version, Tessellate version
- component (`region-ticking`, `region-worker`, `natural-spawning`), event kind
  (`serial-fallback`, `worker-failure`), fallback reason code
- exception class name, such as `java.util.ConcurrentModificationException`
- entity or block-entity type ID being ticked, when known
- the number of reports in the group, the first and last UTC **day** it was seen, and one sample
  stack frame (the first frame that belongs to the suspected mod)
- active, maintainer-curated compatibility rules, which are already public

## What is not exposed

- **Loaded mod lists.** A full mod list can fingerprint a server, so it is never returned.
  Internally it is used only to count distinct configurations (see below).
- Report IDs (`event_id`), raw report rows, or exact timestamps. Times are reduced to UTC days.
- Server addresses, world names, player data or logs. Reports never contain these.
- Rate-limit state, the maintainer-only candidate views, and the promotion SQL.
- Failures attributed to other mods. You can only look up a mod ID you name. The sample frame
  is reporter-supplied text, normally the first frame from that mod's code, and the entity or
  block-entity type can belong to another mod.

### Privacy threshold

Reports carry no server identifier. As a proxy for "distinct servers", the database counts the
distinct sets of loaded mod IDs among the reports that match your query. If there are fewer than
3, the query returns nothing, exactly as if no reports existed, so you can't tell which case you
hit. This keeps a casual lookup of a private, single-server mod ID from returning that one
server's crashes. It is not a guarantee: reports are unauthenticated, so someone who knows the mod
ID can submit forged reports with different mod lists until the threshold is met.
The threshold applies after your filters, so narrowing a query to a single server's
configuration also returns nothing.

The threshold does not count individual reports. One server can send many reports for the same
fault, so a report count says nothing about how many servers are affected, and a per-group
minimum would mostly hide the rare bugs mod developers need to see.

### Treat the data as untrusted

Reports are anonymous and unauthenticated, and anyone with the public key can submit one. Each
text field is returned only when it has the expected shape: mod and version IDs, resource
locations, Java class names, and a stack frame in the `StackTraceElement` format. Anything else
becomes `null`, which keeps arbitrary prose out of what your AI client reads. Treat the values as
evidence, not proof. The suspected mod is the first non-framework frame on the failing stack, so
sometimes it is a caller of the real culprit.

## Limits

- 300 database lookups (`get_mod_failures` and `get_mod_rules`) per hour per source address,
  and 5,000 per hour in total. `explain_reason_code` is unlimited.
- `get_mod_failures` returns at most 200 groups, largest first, and says when it truncated. Use
  `since`, `loader` or `minecraft_version` to narrow the query.

## Protocol details

The server implements the MCP Streamable HTTP transport and supports both protocol eras:

- **2026-07-28** (stateless): each request carries `_meta` with the protocol version and client
  capabilities, plus the `MCP-Protocol-Version`, `Mcp-Method` and `Mcp-Name` headers. Supports
  `server/discover`, `tools/list` and `tools/call`.
- **2025-11-25, 2025-06-18, 2025-03-26** (`initialize` handshake): supports `initialize`,
  `notifications/initialized`, `ping`, `tools/list` and `tools/call`. No session ID is issued.

Every reply is `application/json`. GET and DELETE return `405`, since there is no standalone SSE
stream and no session. An unsupported version returns `400` with error `-32022` and the list of
supported versions.

## For maintainers: deploying

1. Run `supabase/compatibility_reports.sql`, then `supabase/compatibility_mcp.sql`, as `postgres`
   in the SQL editor. Both files are idempotent. The second one adds:
   - `tessellate_mod_failure_summary` (security definer, executable only by `service_role`, so
     the rate limit cannot be skipped by calling it through PostgREST directly)
   - `tessellate_mod_rules` (security invoker, executable by `anon`; the rules are public)
   - `take_tessellate_mcp_rate_limit` (service role only)

   `anon` still cannot read the reports table or the candidate views.
2. Deploy the function with `supabase functions deploy tessellate-mcp`. `supabase/config.toml`
   already sets `verify_jwt = false`, and the function checks the publishable key itself.
3. Optional: to allow browser-based MCP clients, set
   `TESSELLATE_MCP_ALLOWED_ORIGINS=https://origin-one,https://origin-two` as a function secret.

The function reads rules with the caller's publishable key, so their grants are the boundary. It
calls the failure summary with the service key, after the rate limit; that function's own output
rules decide what is exposed. Otherwise the service key is used only to hash source addresses and
to call the rate-limit function. To change the privacy threshold, edit `min_configurations` in
`tessellate_mod_failure_summary`.
