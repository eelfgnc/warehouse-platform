import { useSeller } from '../sellers/api';

/** The company name of a seller. Its ID is not shown: it is only used in addresses. */
export function SellerCompany({ sellerId }: { sellerId: string }) {
  const seller = useSeller(sellerId);
  if (seller.data) return <>{seller.data.companyName}</>;
  return <>{seller.error ? 'Name not available' : 'Loading...'}</>;
}
