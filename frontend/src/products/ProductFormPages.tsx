import { Button, Stack, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useCreateProduct, useProduct, useUpdateProduct } from './api';
import { ProductForm } from './ProductForm';
import type { Product, ProductInput } from './types';

/** UC-CATALOG-001 */
export function ProductCreatePage({ basePath }: { basePath: string }) {
  const navigate = useNavigate();
  const create = useCreateProduct();
  // Sending the same content again (e.g. after a lost connection) must not create a second product.
  const attempt = useRef({ content: '', key: '' });

  const submit = async (input: ProductInput) => {
    const content = JSON.stringify(input);
    if (attempt.current.content !== content) {
      attempt.current = { content, key: crypto.randomUUID() };
    }
    const product = await create.mutateAsync({ input, key: attempt.current.key });
    notifications.show({ message: `${product.name} was created.` });
    void navigate(`${basePath}/${product.id}`, { replace: true });
  };

  return (
    <Stack>
      <Title order={2}>Create product</Title>
      <ProductForm submitLabel="Create product" cancelTo={basePath} onSubmit={submit} />
    </Stack>
  );
}

/** UC-CATALOG-003 */
export function ProductEditPage({ basePath }: { basePath: string }) {
  const { productId = '' } = useParams();
  const query = useProduct(productId);

  // Start from the current server state, not from a cached product with an old version.
  if (query.error && !query.isFetching) {
    return <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />;
  }
  if (!query.data || !query.isFetchedAfterMount) return <LoadingState />;
  return (
    <Stack>
      <Title order={2}>Edit product</Title>
      <EditForm
        key={productId}
        basePath={basePath}
        loaded={query.data}
        reload={async () => (await query.refetch()).data}
      />
    </Stack>
  );
}

interface EditFormProps {
  basePath: string;
  loaded: Product;
  reload: () => Promise<Product | undefined>;
}

function EditForm({ basePath, loaded, reload }: EditFormProps) {
  const navigate = useNavigate();
  // The edited version stays fixed: a background refetch must not turn a stale edit into a valid one.
  const [product, setProduct] = useState(loaded);
  const update = useUpdateProduct(product.id);
  const detail = `${basePath}/${product.id}`;

  return (
    <ProductForm
      key={product.version}
      product={product}
      submitLabel="Save changes"
      cancelTo={detail}
      onSubmit={async (input) => {
        const saved = await update.mutateAsync({ input, version: product.version });
        notifications.show({ message: `${saved.name} was saved.` });
        void navigate(detail, { replace: true });
      }}
      conflictAction={
        <Button
          variant="default"
          onClick={() => void reload().then((current) => current && setProduct(current))}
        >
          Discard my changes and reload
        </Button>
      }
    />
  );
}
