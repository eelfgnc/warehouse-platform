import { Stack, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { useSeller, useUpdateSeller } from './api';
import { SellerForm } from './SellerForm';
import type { Seller } from './types';

/** UC-SELLER-009 */
export function SellerEditPage({ basePath }: { basePath: string }) {
  const { sellerId = '' } = useParams();
  const query = useSeller(sellerId);

  // Start from the current server state, not from a cached one with an old version. Once the form is
  // open, later refetches must not replace it: the typed text is in it, and a stale edit must not
  // turn into a valid one.
  const [opened, setOpened] = useState<{ seller: Seller; revision: number }>();
  if (
    opened?.seller.id !== sellerId &&
    query.isSuccess &&
    query.isFetchedAfterMount &&
    !query.isFetching
  ) {
    setOpened({ seller: query.data, revision: 0 });
  }

  if (opened?.seller.id !== sellerId) {
    return query.error && !query.isFetching ? (
      <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
    ) : (
      <LoadingState />
    );
  }

  const reload = async () => {
    const result = await query.refetch();
    if (result.isSuccess) {
      // a new revision replaces the form and what is typed in it
      setOpened({ seller: result.data, revision: opened.revision + 1 });
    } else {
      notifications.show({
        color: 'red',
        message: 'The seller could not be loaded. Please try again.',
      });
    }
  };

  return (
    <Stack>
      <Title order={2}>Edit seller</Title>
      <EditForm
        key={`${sellerId}-${opened.revision}`}
        seller={opened.seller}
        detail={`${basePath}/${sellerId}`}
        onReload={() => void reload()}
      />
    </Stack>
  );
}

interface EditFormProps {
  seller: Seller;
  detail: string;
  onReload: () => void;
}

function EditForm({ seller, detail, onReload }: EditFormProps) {
  const navigate = useNavigate();
  const update = useUpdateSeller(seller.id);
  // an answer that arrives after the admin has gone elsewhere must not bring them back
  const left = useRef(false);
  useEffect(() => {
    left.current = false;
    return () => {
      left.current = true;
    };
  }, []);

  return (
    <SellerForm
      seller={seller}
      cancelTo={detail}
      onReload={onReload}
      onSubmit={async (input) => {
        const saved = await update.mutateAsync(input);
        notifications.show({ message: `${saved.companyName} was saved.` });
        if (!left.current) void navigate(detail, { replace: true });
      }}
    />
  );
}
