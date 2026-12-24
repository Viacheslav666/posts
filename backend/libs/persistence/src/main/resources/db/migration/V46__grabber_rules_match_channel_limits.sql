-- Grabber quota equals the tariff group/channel cap for every plan, including custom limits.
UPDATE plans
SET limits = jsonb_set(
        COALESCE(limits, '{}'::jsonb),
        '{grabber_rules}',
        limits -> 'channels',
        true
    )
WHERE limits ? 'channels'
  AND jsonb_typeof(limits -> 'channels') = 'number'
  AND (limits -> 'grabber_rules') IS DISTINCT FROM (limits -> 'channels');
