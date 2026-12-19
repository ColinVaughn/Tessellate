# Compatibility reports and rules

This page is for maintainers and for anyone running their own report service. What a server sends
and how to opt out is in the [README](../README.md#failure-reports-and-compatibility-rules).

Both services are Supabase tables behind an Edge Function, created by
`supabase/compatibility_reports.sql`.

## Reports

When parallel ticking fails, Tessellate posts a report to `compatibility.reportEndpoint` with
`compatibility.reportApiKey`. Clients cannot write to the report or rule tables directly. Ingestion
is limited to 60 reports per source address and 5,000 reports in total per hour. Reports come from
untrusted servers and are only input for a maintainer's review.

If the service is unreachable, the server keeps running and logs the failed upload.

To run your own service:

1. Run `supabase/compatibility_reports.sql` in your project.
2. Deploy the `tessellate-report` Edge Function.
3. Set `compatibility.reportEndpoint` and `compatibility.reportApiKey` to your project's function URL
   and public key.

## Rules

The same SQL creates two rule tables that only maintainers can write. At startup, Tessellate applies
the rules whose mod, loader and version match a loaded mod (a version of `*` matches any). A rule can
only reduce parallel work, and reports never create rules.

An entity rule ticks one entity type on the main thread:

```sql
insert into public.tessellate_entity_compatibility_rules
    (mod_id, mod_version, loader, entity_type_id, reason)
values ('example_mod', '1.2.3', 'neoforge', 'example_mod:unsafe_entity',
        'entity tick uses main-thread-only state');
```

A mod rule in `tessellate_mod_compatibility_rules` has one of these `action` values:

| action | effect | `target_id` |
| --- | --- | --- |
| `main_thread_block_entity` | ticks one block entity type on the main thread | the block entity type |
| `serialize_entity_ticks` | never runs two entity ticks at once | empty string |
| `disable_parallel_spawning` | runs natural spawning serially | empty string |
| `force_serial_regions` | ticks regions serially for the session | empty string |

## Reviewing reports

The views `tessellate_entity_compatibility_candidates` and `tessellate_mod_compatibility_candidates`
group repeated failures and show each group as `unreviewed`, `active` or `disabled`. Each row has a
`promotion_sql` column with the insert statement that would create its rule. Only maintainers can
read these views; the public rules key cannot read reports or candidates.
