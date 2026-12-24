import { Stack, Title } from '@mantine/core';
import { useParams } from 'react-router-dom';
import { STAFF_SHIPMENTS_PATH } from './access';
import { InspectionForm } from './InspectionForm';
import { ShipmentSnapshot } from './ShipmentSnapshot';

/** UC-INBOUND-009 */
export function InspectShipmentPage() {
  const { shipmentId = '' } = useParams();
  return (
    <ShipmentSnapshot
      key={shipmentId}
      shipmentId={shipmentId}
      detailPath={`${STAFF_SHIPMENTS_PATH}/${shipmentId}`}
    >
      {({ seen, current, detailPath, reload }) => (
        <Stack>
          <Title order={2}>Inspect {seen.shipmentNumber}</Title>
          <InspectionForm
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
