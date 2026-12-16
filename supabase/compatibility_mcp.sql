-- Read-only, aggregated compatibility data for third-party mod developers (tessellate-mcp).
--
-- Run after supabase/compatibility_reports.sql. Idempotent: safe to re-run.
--
-- Privacy boundary:
--   * tessellate_mod_failure_summary is executable only by service_role, so the MCP function's
--     rate limit cannot be skipped by calling it through PostgREST directly. anon can execute
--     tessellate_mod_rules, and still cannot select from tessellate_compatibility_reports, the
--     candidate views, or private.* tables.
--   * Never returned: loaded_mods, event_id, exact received_at, raw rows, rate-limit state.
--   * Dates are UTC days. Free-text fields come from unauthenticated reports, so each is
--     returned only when it matches a strict shape; anything else becomes null.
--   * A mod's failures are returned only when they come from at least 3 distinct loaded-mod
--     sets (see tessellate_mod_failure_summary). That keeps casual lookups of a private,
--     single-server mod id from returning that server's crashes. It is not a guarantee: reports
--     are unauthenticated, so someone who knows the mod id can submit forged reports to reach
--     the threshold.

do $$
begin
    if not (select rolbypassrls or rolsuper from pg_roles where rolname = current_user) then
        raise exception 'run compatibility_mcp.sql as a role that bypasses RLS (e.g. postgres); '
            'tessellate_mod_failure_summary is SECURITY DEFINER and must read the reports table';
    end if;
end;
$$;

-- Lookups use the existing tessellate_reports_suspected_mod (suspected_mod_id, received_at desc).
create or replace function public.tessellate_mod_failure_summary(
    p_mod_id text,
    p_since date default null,
    p_loader text default null,
    p_minecraft_version text default null
) returns table (
    mod_version text,
    loader text,
    minecraft_version text,
    tessellate_version text,
    component text,
    event_kind text,
    fallback_reason_code text,
    failure_class text,
    entity_type_id text,
    block_entity_type_id text,
    report_count bigint,
    first_seen date,
    last_seen date,
    sample_frame text
)
language plpgsql
stable
security definer
set search_path = ''
as $$
#variable_conflict use_column
declare
    -- Raise to hide more; lower to 1 to disable. Counts distinct sets of loaded mod IDs (not
    -- versions), the closest available proxy for "distinct servers": reports carry no server ID.
    min_configurations constant integer := 3;
    max_rows constant integer := 200;
    configurations integer;
begin
    -- Fabric allows '-' in mod IDs; NeoForge does not. Accept both.
    if p_mod_id is null or p_mod_id !~ '^[a-z][a-z0-9_-]{1,63}$' then
        raise exception 'invalid_mod_id' using errcode = '22023';
    end if;
    if p_loader is not null and p_loader not in ('fabric', 'neoforge') then
        raise exception 'invalid_loader' using errcode = '22023';
    end if;
    if p_minecraft_version is not null
        and p_minecraft_version !~ '^[0-9a-z][0-9a-z.+-]{0,31}$' then
        raise exception 'invalid_minecraft_version' using errcode = '22023';
    end if;
    if p_since is not null and (p_since < date '2024-01-01' or p_since > current_date + 1) then
        raise exception 'invalid_since' using errcode = '22023';
    end if;

    select count(distinct md5(coalesce((
            select string_agg(mods.entry ->> 'id', ',' order by mods.entry ->> 'id')
            from jsonb_array_elements(reports.loaded_mods) as mods(entry)
        ), '')))
    into configurations
    from public.tessellate_compatibility_reports as reports
    where reports.suspected_mod_id = p_mod_id
        and (p_since is null or reports.received_at >= p_since)
        and (p_loader is null or reports.loader = p_loader)
        and (p_minecraft_version is null or reports.minecraft_version = p_minecraft_version);

    -- Same empty answer as "no reports", so callers cannot tell the two apart.
    if configurations < min_configurations then
        return;
    end if;

    return query
    with matching as (
        select
            reports.received_at,
            case when reports.suspected_mod_version ~ '^[A-Za-z0-9][A-Za-z0-9._+-]{0,127}$'
                then reports.suspected_mod_version end as mod_version,
            reports.loader,
            case when reports.minecraft_version ~ '^[0-9a-z][0-9a-z.+-]{0,63}$'
                then reports.minecraft_version end as minecraft_version,
            case when reports.tessellate_version ~ '^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$'
                then reports.tessellate_version end as tessellate_version,
            case when reports.component ~ '^[a-z][a-z0-9-]{0,63}$'
                then reports.component end as component,
            case when reports.event_kind ~ '^[a-z][a-z0-9-]{0,63}$'
                then reports.event_kind end as event_kind,
            reports.fallback_reason_code,
            case when reports.failure_class ~ '^[A-Za-z_$][A-Za-z0-9_$.]{0,255}$'
                then reports.failure_class end as failure_class,
            case when reports.entity_type_id ~ '^[a-z0-9_.-]+:[a-z0-9_./-]+$'
                then reports.entity_type_id end as entity_type_id,
            case when reports.block_entity_type_id ~ '^[a-z0-9_.-]+:[a-z0-9_./-]+$'
                then reports.block_entity_type_id end as block_entity_type_id,
            -- StackTraceElement.toString(): optional loader/module prefix, Class.method, then
            -- (File.java:123), (Unknown Source) or (Native Method). Nothing else is passed on,
            -- which keeps arbitrary prose out of what an LLM client reads.
            case when reports.suspected_frame ~ ('^([A-Za-z0-9_.$-]+(@[A-Za-z0-9_.+-]+)?)?(/[A-Za-z0-9_.$-]*(@[A-Za-z0-9_.+-]+)?)?/?'
                    || '[A-Za-z0-9_$.<>-]+\((Native Method|Unknown Source|[A-Za-z0-9_$.-]+(:[0-9]+)?)\)$')
                then reports.suspected_frame end as frame
        from public.tessellate_compatibility_reports as reports
        where reports.suspected_mod_id = p_mod_id
            and (p_since is null or reports.received_at >= p_since)
            and (p_loader is null or reports.loader = p_loader)
            and (p_minecraft_version is null or reports.minecraft_version = p_minecraft_version)
    )
    select
        matching.mod_version,
        matching.loader,
        matching.minecraft_version,
        matching.tessellate_version,
        matching.component,
        matching.event_kind,
        matching.fallback_reason_code,
        matching.failure_class,
        matching.entity_type_id,
        matching.block_entity_type_id,
        count(*) as report_count,
        min((matching.received_at at time zone 'UTC')::date) as first_seen,
        max((matching.received_at at time zone 'UTC')::date) as last_seen,
        (array_agg(matching.frame order by matching.received_at desc)
            filter (where matching.frame is not null))[1] as sample_frame
    from matching
    group by
        matching.mod_version,
        matching.loader,
        matching.minecraft_version,
        matching.tessellate_version,
        matching.component,
        matching.event_kind,
        matching.fallback_reason_code,
        matching.failure_class,
        matching.entity_type_id,
        matching.block_entity_type_id
    -- report_count, last_seen. Ordinals: the output names are also plpgsql variables.
    order by 11 desc, 13 desc
    limit max_rows;
end;
$$;

revoke all on function public.tessellate_mod_failure_summary(text, date, text, text)
    from public, anon, authenticated;
grant execute on function public.tessellate_mod_failure_summary(text, date, text, text)
    to service_role;

comment on function public.tessellate_mod_failure_summary(text, date, text, text) is
    'Aggregated, non-identifying failure groups for one suspected mod (tessellate-mcp). '
    'Never exposes loaded_mods, event_id or exact timestamps; at most 200 rows.';

-- Rules are already readable by anon through RLS, so this runs as the caller: the existing
-- "read active ... rules" policies stay the only boundary.
create or replace function public.tessellate_mod_rules(p_mod_id text)
returns table (
    mod_id text,
    mod_version text,
    loader text,
    action text,
    target_id text,
    reason text,
    updated_on date
)
language plpgsql
stable
security invoker
set search_path = ''
as $$
#variable_conflict use_column
begin
    if p_mod_id is null or p_mod_id !~ '^[a-z][a-z0-9_-]{1,63}$' then
        raise exception 'invalid_mod_id' using errcode = '22023';
    end if;

    return query
    select rules.mod_id, rules.mod_version, rules.loader, rules.action, rules.target_id,
        rules.reason, rules.updated_on
    from (
        select entity.mod_id, entity.mod_version, entity.loader,
            'main_thread_entity'::text as action, entity.entity_type_id as target_id,
            entity.reason, (entity.updated_at at time zone 'UTC')::date as updated_on
        from public.tessellate_entity_compatibility_rules as entity
        where entity.mod_id = p_mod_id and entity.enabled
        union all
        select modrule.mod_id, modrule.mod_version, modrule.loader, modrule.action,
            nullif(modrule.target_id, ''), modrule.reason,
            (modrule.updated_at at time zone 'UTC')::date
        from public.tessellate_mod_compatibility_rules as modrule
        where modrule.mod_id = p_mod_id and modrule.enabled
    ) as rules
    order by rules.action, rules.target_id nulls first, rules.mod_version, rules.loader
    limit 500;
end;
$$;

revoke all on function public.tessellate_mod_rules(text) from public, anon, authenticated;
grant execute on function public.tessellate_mod_rules(text) to anon, service_role;

comment on function public.tessellate_mod_rules(text) is
    'Active entity and mod compatibility rules for one mod (tessellate-mcp).';

-- Per-source request budget for the MCP function. Shares the private counter table with
-- ingestion; MCP buckets are HMACs of a different input, and the global bucket has its own name.
-- Only the Edge Function's service role can call it, so anon cannot burn or reset budgets.
create or replace function public.take_tessellate_mcp_rate_limit(p_bucket text)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
    current_window timestamptz := date_trunc('hour', now());
    accepted_count integer;
begin
    if p_bucket !~ '^[0-9a-f]{64}$' then
        raise exception 'invalid_rate_limit_bucket' using errcode = '22023';
    end if;

    insert into private.tessellate_report_rate_limits (
        bucket, window_started_at, request_count
    ) values (p_bucket, current_window, 1)
    on conflict (bucket, window_started_at) do update
        set request_count = private.tessellate_report_rate_limits.request_count + 1
        where private.tessellate_report_rate_limits.request_count < 300
    returning request_count into accepted_count;
    if accepted_count is null then
        raise exception 'rate_limit_exceeded' using errcode = 'P0001';
    end if;

    accepted_count := null;
    insert into private.tessellate_report_rate_limits (
        bucket, window_started_at, request_count
    ) values ('mcp-global', current_window, 1)
    on conflict (bucket, window_started_at) do update
        set request_count = private.tessellate_report_rate_limits.request_count + 1
        where private.tessellate_report_rate_limits.request_count < 5000
    returning request_count into accepted_count;
    if accepted_count is null then
        raise exception 'rate_limit_exceeded' using errcode = 'P0001';
    end if;

    if random() < 0.01 then
        delete from private.tessellate_report_rate_limits
        where window_started_at < current_window - interval '24 hours';
    end if;
end;
$$;

revoke all on function public.take_tessellate_mcp_rate_limit(text)
    from public, anon, authenticated;
grant execute on function public.take_tessellate_mcp_rate_limit(text) to service_role;
