-- Exact barcode match of the product search (architecture/database/catalog-service.md, section 3.1).
CREATE INDEX ix_product_barcode ON product (barcode) WHERE barcode IS NOT NULL;
