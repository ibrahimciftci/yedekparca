ALTER TABLE product_offers
    ADD COLUMN name VARCHAR(200),
    ADD COLUMN description VARCHAR(4000),
    ADD COLUMN category VARCHAR(100),
    ADD COLUMN brand VARCHAR(100),
    ADD COLUMN oem_number VARCHAR(100);

UPDATE product_offers o
SET name = c.name,
    description = c.description,
    category = c.category,
    brand = c.brand,
    oem_number = c.oem_number
FROM catalog_products c
WHERE c.id = o.catalog_product_id;

ALTER TABLE product_offers
    ALTER COLUMN name SET NOT NULL,
    ALTER COLUMN category SET NOT NULL,
    ALTER COLUMN brand SET NOT NULL,
    ALTER COLUMN catalog_product_id DROP NOT NULL;

-- Retain the legacy duplicate rule for catalog-linked offers while allowing independent listings.
DROP INDEX uk_offer_seller_catalog_condition;
CREATE UNIQUE INDEX uk_offer_seller_catalog_condition
    ON product_offers(seller_id, catalog_product_id, product_condition)
    WHERE catalog_product_id IS NOT NULL;

ALTER TABLE product_vehicle_compatibilities
    ADD COLUMN offer_id BIGINT REFERENCES product_offers(id);

-- Copy, do not move, catalog compatibility rows so old catalog API consumers remain intact.
INSERT INTO product_vehicle_compatibilities
    (offer_id, vehicle_model_id, vehicle_brand, vehicle_model, year_from, year_to, engine_info)
SELECT o.id, c.vehicle_model_id, c.vehicle_brand, c.vehicle_model, c.year_from, c.year_to, c.engine_info
FROM product_offers o
JOIN product_vehicle_compatibilities c ON c.catalog_product_id = o.catalog_product_id;

CREATE INDEX idx_vehicle_compat_offer ON product_vehicle_compatibilities(offer_id);
