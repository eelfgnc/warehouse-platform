import { Anchor, Button, Loader, Select, Stack } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { MAX_PAGE_SIZE } from '../api/paging';
import { errorMessage } from '../api/problemMessages';
import { useProducts } from '../products/api';
import type { Product } from '../products/types';

interface ProductPickerProps {
  /** Products that are already on a line: one line per product (BR-2). */
  chosen: ReadonlySet<string>;
  onPick: (product: Product) => void;
  disabledReason?: string;
  error?: React.ReactNode;
}

/** Searches the seller's own active products and adds the chosen one. */
export function ProductPicker({ chosen, onPick, disabledReason, error }: ProductPickerProps) {
  const [search, setSearch] = useState('');
  const [debounced] = useDebouncedValue(search.trim(), 300);
  const products = useProducts({
    q: debounced || undefined,
    active: true,
    page: 0,
    // the catalog maximum, as many as a shipment has lines
    size: MAX_PAGE_SIZE,
    sort: ['name,asc'],
  });
  const found = products.data?.content ?? [];
  const noProducts = products.isSuccess && !debounced && found.length === 0;
  const total = products.data?.page.totalElements ?? 0;
  const more = total > found.length;

  let nothingFound = 'No other active product matches';
  if (products.isLoading) nothingFound = 'Loading products…';
  else if (noProducts) nothingFound = 'You have no active products yet';
  else if (more) nothingFound = 'Type to search: not all matching products are listed';

  return (
    <Stack gap="xs" align="flex-start">
      <Select
        label="Add product"
        placeholder="Search by SKU, name or barcode"
        description={
          disabledReason ??
          (more
            ? `Listing ${found.length} of ${total.toLocaleString('en-US')} products. Type to find others.`
            : undefined)
        }
        disabled={disabledReason !== undefined}
        searchable
        w="100%"
        value={null}
        searchValue={search}
        onSearchChange={setSearch}
        // the server has already searched, also by barcode
        filter={({ options }) => options}
        data={found
          .filter((p) => !chosen.has(p.id))
          .map((p) => ({ value: p.id, label: `${p.sku} · ${p.name}` }))}
        nothingFoundMessage={nothingFound}
        rightSection={products.isFetching ? <Loader size="xs" /> : undefined}
        error={products.error ? errorMessage(products.error) : error}
        // Enter in this search must not save the whole draft
        onKeyDown={(e) => {
          if (e.key === 'Enter') e.preventDefault();
        }}
        onChange={(id) => {
          const product = found.find((p) => p.id === id);
          if (!product) return;
          onPick(product);
          setSearch('');
        }}
      />
      {products.error && (
        <Button variant="default" size="xs" onClick={() => void products.refetch()}>
          Load products again
        </Button>
      )}
      {noProducts && (
        <Anchor component={Link} to="/seller/products/new" size="sm">
          Create a product
        </Anchor>
      )}
    </Stack>
  );
}
