import { handle, LEGACY_VERSIONS, MODERN_VERSIONS, rateLimitBucket, TOOLS } from "./index.ts";

const PUBLISHABLE = "sb_publishable_test";
const SERVICE = "sb_secret_test";
const URL_BASE = "https://project.supabase.invalid";
const MODERN = MODERN_VERSIONS[0];

type Body = Record<string, unknown>;
interface Call {
  url: string;
  apikey: string | null;
  body: Body;
}

function setEnv() {
  Deno.env.set("SUPABASE_URL", URL_BASE);
  Deno.env.set("SUPABASE_PUBLISHABLE_KEYS", JSON.stringify({ default: PUBLISHABLE }));
  Deno.env.set("SUPABASE_SECRET_KEYS", JSON.stringify({ default: SERVICE }));
  Deno.env.delete("TESSELLATE_MCP_ALLOWED_ORIGINS");
}

/** Replaces fetch for one test; `reply` decides each upstream response. */
async function withFetch(
  reply: (call: Call) => Response,
  test: (calls: Call[]) => Promise<void>,
) {
  setEnv();
  const original = globalThis.fetch;
  const calls: Call[] = [];
  // async so a throwing reply becomes a rejected promise, as a real fetch failure does.
  // deno-lint-ignore require-await
  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const headers = new Headers(init?.headers);
    const call = {
      url: String(input),
      apikey: headers.get("apikey"),
      body: JSON.parse(String(init?.body ?? "{}")),
    };
    calls.push(call);
    return reply(call);
  }) as typeof fetch;
  try {
    await test(calls);
  } finally {
    globalThis.fetch = original;
  }
}

function noUpstream(): Response {
  throw new Error("unexpected upstream call");
}

function post(message: unknown, headers: Record<string, string> = {}): Request {
  return new Request("https://example.invalid/functions/v1/tessellate-mcp", {
    method: "POST",
    headers: {
      apikey: PUBLISHABLE,
      "content-type": "application/json",
      accept: "application/json, text/event-stream",
      "x-forwarded-for": "192.0.2.10",
      ...headers,
    },
    body: JSON.stringify(message),
  });
}

function modernMeta() {
  return {
    "io.modelcontextprotocol/protocolVersion": MODERN,
    "io.modelcontextprotocol/clientCapabilities": {},
    "io.modelcontextprotocol/clientInfo": { name: "test", version: "1" },
  };
}

function modernHeaders(method: string, name?: string): Record<string, string> {
  const headers: Record<string, string> = {
    "mcp-protocol-version": MODERN,
    "mcp-method": method,
  };
  if (name !== undefined) {
    headers["mcp-name"] = name;
  }
  return headers;
}

function assert(condition: unknown, message: string): asserts condition {
  if (!condition) {
    throw new Error(message);
  }
}

function assertEquals(actual: unknown, expected: unknown, message: string) {
  const a = JSON.stringify(actual);
  const e = JSON.stringify(expected);
  if (a !== e) {
    throw new Error(`${message}: expected ${e}, got ${a}`);
  }
}

// deno-lint-ignore no-explicit-any
async function body(response: Response): Promise<any> {
  return JSON.parse(await response.text());
}

const SUMMARY_ROW = {
  mod_version: "1.2.3",
  loader: "neoforge",
  minecraft_version: "1.21.1",
  tessellate_version: "1.2.11",
  component: "region-ticking",
  event_kind: "serial-fallback",
  fallback_reason_code: "unloaded_chunk",
  failure_class: null,
  entity_type_id: "examplemod:golem",
  block_entity_type_id: null,
  report_count: 7,
  first_seen: "2026-11-01",
  last_seen: "2026-12-10",
  sample_frame: "TRANSFORMER/examplemod@1.2.3/com.example.Golem.tick(Golem.java:42)",
};

function upstream(call: Call): Response {
  if (call.url.endsWith("/rpc/take_tessellate_mcp_rate_limit")) {
    return new Response(null, { status: 204 });
  }
  if (call.url.endsWith("/rpc/tessellate_mod_failure_summary")) {
    return Response.json([SUMMARY_ROW]);
  }
  if (call.url.endsWith("/rpc/tessellate_mod_rules")) {
    return Response.json([{
      mod_id: "examplemod", mod_version: "*", loader: "any", action: "main_thread_entity",
      target_id: "examplemod:golem", reason: "tick reads a global map", updated_on: "2026-12-01",
    }]);
  }
  return new Response("not found", { status: 404 });
}

Deno.test("legacy initialize negotiates the requested or newest legacy version", async () => {
  await withFetch(noUpstream, async () => {
    for (const [requested, expected] of [
      ["2025-06-18", "2025-06-18"],
      ["2025-03-26", "2025-03-26"],
      ["2024-11-05", LEGACY_VERSIONS[0]],
      ["2099-01-01", LEGACY_VERSIONS[0]],
    ]) {
      const response = await handle(post({
        jsonrpc: "2.0", id: 1, method: "initialize",
        params: { protocolVersion: requested, capabilities: {}, clientInfo: { name: "t", version: "1" } },
      }));
      assertEquals(response.status, 200, "initialize status");
      assert(response.headers.get("content-type")?.startsWith("application/json"), "json reply");
      assert(!response.headers.has("mcp-session-id"), "no session minted");
      const reply = await body(response);
      assertEquals(reply.result.protocolVersion, expected, `negotiated for ${requested}`);
      assertEquals(reply.result.capabilities, { tools: { listChanged: false } }, "capabilities");
      assertEquals(reply.result.serverInfo.name, "tessellate-compatibility", "serverInfo");
    }
  });
});

Deno.test("legacy notifications are accepted with 202 and no body", async () => {
  await withFetch(noUpstream, async () => {
    const response = await handle(post(
      { jsonrpc: "2.0", method: "notifications/initialized" },
      { "mcp-protocol-version": "2025-11-25" },
    ));
    assertEquals(response.status, 202, "notification status");
    assertEquals(await response.text(), "", "notification body");
  });
});

Deno.test("legacy ping, tools/list and unsupported version header", async () => {
  await withFetch(noUpstream, async () => {
    const ping = await body(await handle(post(
      { jsonrpc: "2.0", id: "p", method: "ping" }, { "mcp-protocol-version": "2025-11-25" })));
    assertEquals(ping, { jsonrpc: "2.0", id: "p", result: {} }, "ping");

    const list = await body(await handle(post(
      { jsonrpc: "2.0", id: 2, method: "tools/list" }, { "mcp-protocol-version": "2025-06-18" })));
    assertEquals(list.result.tools.map((tool: { name: string }) => tool.name),
      ["explain_reason_code", "get_mod_failures", "get_mod_rules"], "tool names");
    assert(list.result.resultType === undefined, "no modern fields in legacy replies");

    // A 2025-03-26 client sends no version header.
    const headerless = await handle(post({ jsonrpc: "2.0", id: 3, method: "tools/list" }));
    assertEquals(headerless.status, 200, "headerless legacy request accepted");

    const unsupported = await handle(post(
      { jsonrpc: "2.0", id: 4, method: "tools/list" }, { "mcp-protocol-version": "1999-01-01" }));
    assertEquals(unsupported.status, 400, "unsupported version status");
    const error = await body(unsupported);
    assertEquals(error.error.code, -32022, "unsupported version code");
    assert(error.error.data.supported.includes(MODERN), "supported list");
  });
});

Deno.test("modern server/discover and tools/list carry resultType, cache hints and serverInfo", async () => {
  await withFetch(noUpstream, async () => {
    const discover = await body(await handle(post(
      { jsonrpc: "2.0", id: 1, method: "server/discover", params: { _meta: modernMeta() } },
      modernHeaders("server/discover"))));
    assertEquals(discover.result.resultType, "complete", "discover resultType");
    assertEquals(discover.result.supportedVersions, [...MODERN_VERSIONS, ...LEGACY_VERSIONS],
      "supported versions");
    assertEquals(discover.result.cacheScope, "public", "discover cacheScope");
    assertEquals(discover.result._meta["io.modelcontextprotocol/serverInfo"].name,
      "tessellate-compatibility", "discover serverInfo");

    const list = await body(await handle(post(
      { jsonrpc: "2.0", id: 2, method: "tools/list", params: { _meta: modernMeta() } },
      modernHeaders("tools/list"))));
    assertEquals(list.result.tools.length, TOOLS.length, "modern tool count");
    assert(typeof list.result.ttlMs === "number", "tools/list ttlMs");
    assertEquals(list.result.resultType, "complete", "tools/list resultType");
  });
});

Deno.test("modern requests validate mirrored headers and protocol version", async () => {
  await withFetch(noUpstream, async () => {
    const mismatch = await handle(post(
      { jsonrpc: "2.0", id: 1, method: "tools/list", params: { _meta: modernMeta() } },
      modernHeaders("tools/call")));
    assertEquals(mismatch.status, 400, "Mcp-Method mismatch status");
    assertEquals((await body(mismatch)).error.code, -32020, "HeaderMismatch");

    const missingName = await handle(post(
      { jsonrpc: "2.0", id: 2, method: "tools/call",
        params: { name: "explain_reason_code", arguments: {}, _meta: modernMeta() } },
      modernHeaders("tools/call")));
    assertEquals((await body(missingName)).error.code, -32020, "missing Mcp-Name");

    const encodedName = await handle(post(
      { jsonrpc: "2.0", id: 3, method: "tools/call",
        params: { name: "explain_reason_code", arguments: { code: "unloaded_chunk" }, _meta: modernMeta() } },
      modernHeaders("tools/call", `=?base64?${btoa("explain_reason_code")}?=`)));
    assertEquals(encodedName.status, 200, "base64 Mcp-Name accepted");

    const meta = { ...modernMeta(), "io.modelcontextprotocol/protocolVersion": "2030-01-01" };
    const unsupported = await handle(post(
      { jsonrpc: "2.0", id: 4, method: "tools/list", params: { _meta: meta } },
      { "mcp-protocol-version": "2030-01-01", "mcp-method": "tools/list" }));
    assertEquals(unsupported.status, 400, "unsupported modern version status");
    const error = await body(unsupported);
    assertEquals(error.error.code, -32022, "UnsupportedProtocolVersion");
    assertEquals(error.error.data.requested, "2030-01-01", "requested version echoed");

    const noCapabilities = await handle(post(
      { jsonrpc: "2.0", id: 5, method: "tools/list",
        params: { _meta: { "io.modelcontextprotocol/protocolVersion": MODERN } } },
      modernHeaders("tools/list")));
    assertEquals(noCapabilities.status, 400, "missing clientCapabilities status");
    assertEquals((await body(noCapabilities)).error.code, -32602, "missing meta is invalid params");

    const unknownMethod = await handle(post(
      { jsonrpc: "2.0", id: 6, method: "initialize", params: { _meta: modernMeta() } },
      modernHeaders("initialize")));
    assertEquals(unknownMethod.status, 404, "modern unknown method status");
    assertEquals((await body(unknownMethod)).error.code, -32601, "method not found");
  });
});

Deno.test("get_mod_failures calls the service-only summary after a rate-limit check", async () => {
  await withFetch(upstream, async calls => {
    const response = await handle(post(
      { jsonrpc: "2.0", id: 7, method: "tools/call", params: {
        name: "get_mod_failures",
        arguments: { mod_id: "examplemod", loader: "neoforge", since: "2026-01-01" },
        _meta: modernMeta(),
      } },
      modernHeaders("tools/call", "get_mod_failures")));
    assertEquals(response.status, 200, "tools/call status");
    const reply = await body(response);
    assertEquals(reply.result.resultType, "complete", "resultType");
    assert(!reply.result.isError, "not an error");
    const structured = reply.result.structuredContent;
    assertEquals(structured.groups, [SUMMARY_ROW], "groups passed through");
    assertEquals(structured.truncated, false, "not truncated");
    assert(structured.explanations.unloaded_chunk, "reason code explained");
    assert(reply.result.content[0].text.includes("examplemod"), "text content");

    assertEquals(calls.length, 2, "rate limit then data");
    assertEquals(calls[0].url, `${URL_BASE}/rest/v1/rpc/take_tessellate_mcp_rate_limit`, "rate url");
    assertEquals(calls[0].apikey, SERVICE, "rate limit uses the service key");
    assert(/^[0-9a-f]{64}$/.test(String(calls[0].body.p_bucket)), "hashed bucket");
    assertEquals(calls[1].url, `${URL_BASE}/rest/v1/rpc/tessellate_mod_failure_summary`, "data url");
    assertEquals(calls[1].apikey, SERVICE, "the summary RPC is service-role only");
    assertEquals(calls[1].body, {
      p_mod_id: "examplemod", p_since: "2026-01-01", p_loader: "neoforge", p_minecraft_version: null,
    }, "RPC arguments");
  });
});

Deno.test("get_mod_rules and explain_reason_code (legacy client)", async () => {
  await withFetch(upstream, async calls => {
    const rules = await body(await handle(post(
      { jsonrpc: "2.0", id: 8, method: "tools/call",
        params: { name: "get_mod_rules", arguments: { mod_id: "examplemod" } } },
      { "mcp-protocol-version": "2025-11-25" })));
    assertEquals(rules.result.structuredContent.rule_count, 1, "rule count");
    assertEquals(calls[1].url, `${URL_BASE}/rest/v1/rpc/tessellate_mod_rules`, "rules url");
    assertEquals(calls[1].apikey, PUBLISHABLE, "rules use the publishable key");

    const explained = await body(await handle(post(
      { jsonrpc: "2.0", id: 9, method: "tools/call",
        params: { name: "explain_reason_code", arguments: { code: "worker_exception" } } })));
    assert(explained.result.content[0].text.includes("executeOnMainThread"), "fix names the API");
    assertEquals(calls.length, 2, "explain_reason_code needs no database");

    const all = await body(await handle(post(
      { jsonrpc: "2.0", id: 10, method: "tools/call",
        params: { name: "explain_reason_code", arguments: {} } })));
    assert(all.result.structuredContent.codes.scheduled_tick_cross_region, "lists all codes");

    const unknown = await body(await handle(post(
      { jsonrpc: "2.0", id: 11, method: "tools/call",
        params: { name: "explain_reason_code", arguments: { code: "nope" } } })));
    assertEquals(unknown.result.isError, true, "unknown code is a tool error");

    const inherited = await body(await handle(post(
      { jsonrpc: "2.0", id: 12, method: "tools/call",
        params: { name: "explain_reason_code", arguments: { code: "constructor" } } })));
    assertEquals(inherited.result.isError, true, "inherited object keys are not codes");
  });
});

Deno.test("invalid tool input is a tool error and never reaches the database", async () => {
  await withFetch(noUpstream, async () => {
    for (const args of [
      { mod_id: "Example Mod" },
      { mod_id: "x" },
      { mod_id: "examplemod'; drop table x; --" },
      {},
      { mod_id: "examplemod", loader: "forge" },
      { mod_id: "examplemod", since: "2026-02-30" },
      { mod_id: "examplemod", minecraft_version: "1.21 OR 1=1" },
    ]) {
      const reply = await body(await handle(post(
        { jsonrpc: "2.0", id: 12, method: "tools/call",
          params: { name: "get_mod_failures", arguments: args } })));
      assertEquals(reply.result.isError, true, `rejected ${JSON.stringify(args)}`);
    }
  });
});

Deno.test("unknown tool is a JSON-RPC invalid-params error", async () => {
  await withFetch(noUpstream, async () => {
    const reply = await body(await handle(post(
      { jsonrpc: "2.0", id: 13, method: "tools/call",
        params: { name: "delete_reports", arguments: {} } })));
    assertEquals(reply.error.code, -32602, "unknown tool code");
    assertEquals(reply.id, 13, "id echoed");
  });
});

Deno.test("rate limiting and upstream failures surface as tool errors", async () => {
  await withFetch(
    () => new Response(JSON.stringify({ message: "rate_limit_exceeded" }), { status: 400 }),
    async calls => {
      const reply = await body(await handle(post(
        { jsonrpc: "2.0", id: 14, method: "tools/call",
          params: { name: "get_mod_rules", arguments: { mod_id: "examplemod" } } })));
      assertEquals(reply.result.isError, true, "rate limit is a tool error");
      assert(reply.result.content[0].text.includes("rate limit"), "rate limit message");
      assertEquals(calls.length, 1, "no data call after the limit");
    },
  );
});

Deno.test("transport: method not allowed, auth, origin, parse errors and batches", async () => {
  await withFetch(noUpstream, async () => {
    for (const method of ["GET", "DELETE", "PUT"]) {
      const response = await handle(new Request("https://example.invalid", { method }));
      assertEquals(response.status, 405, `${method} status`);
      assertEquals(response.headers.get("allow"), "POST", `${method} allow header`);
    }

    const noKey = await handle(post({ jsonrpc: "2.0", id: 1, method: "ping" }, { apikey: "" }));
    assertEquals(noKey.status, 401, "missing key");
    const serviceKey = await handle(post({ jsonrpc: "2.0", id: 1, method: "ping" }, { apikey: SERVICE }));
    assertEquals(serviceKey.status, 401, "service key is not accepted from callers");
    const bearer = await handle(post({ jsonrpc: "2.0", id: 1, method: "ping" },
      { apikey: "", authorization: `Bearer ${PUBLISHABLE}` }));
    assertEquals(bearer.status, 200, "publishable key as bearer token");

    const origin = await handle(post({ jsonrpc: "2.0", id: 1, method: "ping" },
      { origin: "https://evil.invalid" }));
    assertEquals(origin.status, 403, "foreign origin");
    Deno.env.set("TESSELLATE_MCP_ALLOWED_ORIGINS", "https://inspector.invalid");
    const allowed = await handle(post({ jsonrpc: "2.0", id: 1, method: "ping" },
      { origin: "https://inspector.invalid" }));
    assertEquals(allowed.status, 200, "allow-listed origin");

    const parse = await handle(new Request("https://example.invalid", {
      method: "POST", headers: { apikey: PUBLISHABLE }, body: "{not json",
    }));
    assertEquals(parse.status, 400, "parse error status");
    assertEquals((await body(parse)).error.code, -32700, "parse error code");

    const batch = await handle(post([{ jsonrpc: "2.0", id: 1, method: "ping" }]));
    assertEquals(batch.status, 400, "batches rejected");
    assertEquals((await body(batch)).error.code, -32600, "invalid request code");

    const large = await handle(post({ jsonrpc: "2.0", id: 1, method: "ping", params: { pad: "x".repeat(70000) } }));
    assertEquals(large.status, 413, "oversized body");

    const chunk = new TextEncoder().encode("x".repeat(16384));
    let sent = 0;
    const stream = new ReadableStream<Uint8Array>({
      pull(controller) {
        sent++;
        controller.enqueue(chunk);
        if (sent > 64) {
          controller.close();
        }
      },
    });
    const chunked = await handle(new Request("https://example.invalid/functions/v1/tessellate-mcp", {
      method: "POST",
      headers: { apikey: PUBLISHABLE, "content-type": "application/json" },
      body: stream,
      duplex: "half",
    } as RequestInit));
    assertEquals(chunked.status, 413, "oversized body without Content-Length");
    assert(sent < 64, "stopped reading once over the limit");
  });
});

Deno.test("rate-limit buckets hide addresses and differ from ingestion buckets", async () => {
  const request = (address: string) => new Request("https://example.invalid", {
    headers: { "x-forwarded-for": address },
  });
  const first = await rateLimitBucket(request("192.0.2.1"), "secret");
  const repeated = await rateLimitBucket(request("192.0.2.1"), "secret");
  const second = await rateLimitBucket(request("192.0.2.2"), "secret");
  assert(/^[0-9a-f]{64}$/.test(first), "hex bucket");
  assert(first === repeated && first !== second, "stable and distinct");
  const { rateLimitBucket: ingestionBucket } = await import("../tessellate-report/index.ts");
  assert(first !== await ingestionBucket(request("192.0.2.1"), "secret"),
    "MCP and ingestion budgets are separate");
});
