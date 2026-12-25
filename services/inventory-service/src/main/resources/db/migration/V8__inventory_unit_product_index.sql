-- The staff unit list may be filtered by product alone (UC-INVENTORY-003, admin without warehouse or seller filter),
-- which no index of V3 serves. stock_item has the same index for the same case (ix_stock_item_product).
CREATE INDEX ix_inventory_unit_product ON inventory_unit (product_id);
