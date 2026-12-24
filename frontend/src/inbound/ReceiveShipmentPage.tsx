import { Stack, Title } from '@mantine/core';
import { useParams } from 'react-router-dom';
import { STAFF_SHIPMENTS_PATH } from './access';
import { ReceiptForm } from './ReceiptForm';
import { ShipmentSnapshot } from './ShipmentSnapshot';

/** UC-INBOUND-008 */
export function ReceiveShipmentPage() {
  const { shipmentId = '' } = useParams();
  return (
    <ShipmentSnapshot
      key={shipmentId}
      shipmentId={shipmentId}
      detailPath={`${STAFF_SHIPMENTS_PATH}/${shipmentId}`}
    >
      {({ seen, current, detailPath, reload }) => (
        <Stack>
          <Title order={2}>Receive {seen.shipmentNumber}</Title>
          <ReceiptForm
            // a newer version has to be taken over on purpose and starts the count again
            key={seen.version}
            shipment={seen}
            current={current}
            detailPath={detailPath}
            onReload={reload}
          />
        </Stack>
      )}
    </ShipmentSnapshot>
  );
}
