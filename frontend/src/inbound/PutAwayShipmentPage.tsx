import { Stack, Title } from '@mantine/core';
import { useParams } from 'react-router-dom';
import { STAFF_SHIPMENTS_PATH } from './access';
import { PutAwayForm } from './PutAwayForm';
import { ShipmentSnapshot } from './ShipmentSnapshot';

/** UC-INBOUND-010 */
export function PutAwayShipmentPage() {
  const { shipmentId = '' } = useParams();
  return (
    <ShipmentSnapshot
      key={shipmentId}
      shipmentId={shipmentId}
      detailPath={`${STAFF_SHIPMENTS_PATH}/${shipmentId}`}
    >
      {({ current, detailPath }) => (
        <Stack>
          <Title order={2}>Put away {current.shipmentNumber}</Title>
          <PutAwayForm shipment={current} detailPath={detailPath} />
        </Stack>
      )}
    </ShipmentSnapshot>
  );
}
