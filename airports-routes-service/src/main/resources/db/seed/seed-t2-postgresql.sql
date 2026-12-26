DO $seed$
DECLARE
    opo_id BIGINT;
    lis_id BIGINT;
BEGIN
    INSERT INTO airport (
        iata_code, name, city, country, region, timezone,
        operational_hours, status, latitude, longitude
    ) VALUES (
        'OPO', 'Francisco Sa Carneiro Airport', 'Porto', 'Portugal',
        'Europe', 'Europe/Lisbon', '24/7', 'OPERATIONAL', 41.2481, -8.6814
    )
    ON CONFLICT (iata_code) DO UPDATE SET
        name = EXCLUDED.name, city = EXCLUDED.city, country = EXCLUDED.country,
        region = EXCLUDED.region, timezone = EXCLUDED.timezone,
        operational_hours = EXCLUDED.operational_hours, status = EXCLUDED.status,
        latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude
    RETURNING id INTO opo_id;

    INSERT INTO airport (
        iata_code, name, city, country, region, timezone,
        operational_hours, status, latitude, longitude
    ) VALUES (
        'LIS', 'Humberto Delgado Airport', 'Lisbon', 'Portugal',
        'Europe', 'Europe/Lisbon', '24/7', 'OPERATIONAL', 38.7742, -9.1342
    )
    ON CONFLICT (iata_code) DO UPDATE SET
        name = EXCLUDED.name, city = EXCLUDED.city, country = EXCLUDED.country,
        region = EXCLUDED.region, timezone = EXCLUDED.timezone,
        operational_hours = EXCLUDED.operational_hours, status = EXCLUDED.status,
        latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude
    RETURNING id INTO lis_id;

    DELETE FROM airport_runways WHERE airport_id IN (opo_id, lis_id);
    INSERT INTO airport_runways (airport_id, name, length, orientation) VALUES
        (opo_id, '17/35', 3500, '170/350'),
        (lis_id, '03/21', 2800, '030/210');

    INSERT INTO aircraft_certification (airport_id, aircraft_model_name)
    VALUES (opo_id, 'A320'), (lis_id, 'A320')
    ON CONFLICT (airport_id, aircraft_model_name) DO NOTHING;

    INSERT INTO route (
        origin_iata_code, destination_iata_code,
        estimated_flight_time, minimum_range, minimum_capacity, status
    ) VALUES ('OPO', 'LIS', 60, 300.0, 100, 'ACTIVE')
    ON CONFLICT (origin_iata_code, destination_iata_code) DO UPDATE SET
        estimated_flight_time = EXCLUDED.estimated_flight_time,
        minimum_range = EXCLUDED.minimum_range,
        minimum_capacity = EXCLUDED.minimum_capacity,
        status = EXCLUDED.status;
END
$seed$;
