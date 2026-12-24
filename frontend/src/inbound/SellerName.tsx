import { useSeller } from '../sellers/api';

/** The staff view of a shipment names its seller only by ID; the ID stays if the name is unknown. */
export function SellerName({ sellerId }: { sellerId: string }) {
  return <>{useSeller(sellerId).data?.companyName ?? sellerId}</>;
}
