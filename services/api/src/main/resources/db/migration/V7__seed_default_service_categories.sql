INSERT INTO service_categories (id, slug, name, description, base_price_hint, currency, is_active)
VALUES
    ('11111111-1111-4111-8111-111111111101', 'plumbing', 'Plumbing', 'Leak repairs, pipe fitting, drain clearing, and bathroom fixtures.', 45.00, 'USD', TRUE),
    ('11111111-1111-4111-8111-111111111102', 'electrical', 'Electrical', 'Circuit breaker diagnostics, wiring, outlet and lighting installation.', 50.00, 'USD', TRUE),
    ('11111111-1111-4111-8111-111111111103', 'hvac-repair', 'HVAC & Cooling', 'Air conditioning servicing, thermostat troubleshooting, and ventilation.', 65.00, 'USD', TRUE),
    ('11111111-1111-4111-8111-111111111104', 'roadside-assistance', 'Roadside Assistance', 'Jump starts, tire changes, emergency lockout, and mobile diagnostics.', 55.00, 'USD', TRUE),
    ('11111111-1111-4111-8111-111111111105', 'appliance-repair', 'Appliance Repair', 'Washer, refrigerator, oven, and home appliance maintenance.', 60.00, 'USD', TRUE),
    ('11111111-1111-4111-8111-111111111106', 'locksmith', 'Locksmith', 'Residential lock replacement, rekeying, and emergency entry.', 50.00, 'USD', TRUE)
ON CONFLICT (slug) DO NOTHING;
