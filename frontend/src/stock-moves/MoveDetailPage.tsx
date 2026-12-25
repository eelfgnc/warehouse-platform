import { Alert, Button, Group, Stack, Table, Text, Title } from '@mantine/core';
import { Link, useParams } from 'react-router-dom';
import { errorMessage } from '../api/problemMessages';
import { ErrorState } from '../components/ErrorState';
import { LoadingState } from '../components/LoadingState';
import { LOCATIONS_PATH } from '../locations/paths';
import { useStaffNames } from '../orders/staffNames';
import { formatDateTime } from '../products/labels';
import { STAFF_UNITS_PATH } from '../stock/staffPaths';
import { isUuid } from '../stock/staffFilters';
import { Wrap } from '../stock/Wrap';
import { useWarehouses } from '../warehouses/api';
import { useStockMove } from './api';
import { count } from './moveValues';
import { MOVES_PATH, moveFromPath, NEW_MOVE_PATH } from './paths';
import type { StockMoveDetail } from './types';

const WAREHOUSE_SORT = ['code,asc'];

function Move({ move }: { move: StockMoveDetail }) {
  const nameOf = useStaffNames([move.movedByUserId]);
  const warehouse = useWarehouses(WAREHOUSE_SORT).data?.find((w) => w.id === move.warehouseId);
  const location = (id: string, code: string | undefined) => (
    <Button component={Link} to={`${LOCATIONS_PATH}/${id}`} variant="default">
      {code ?? 'Not known yet'}
    </Button>
  );
  const rows: [string, React.ReactNode][] = [
    ['SKU', move.sku],
    ['Quantity', count(move.quantity)],
    ['From', location(move.fromLocationId, move.fromLocationCode)],
    ['To', location(move.toLocationId, move.toLocationCode)],
    ['Warehouse', warehouse?.code ?? move.warehouseId],
    ['Moved', formatDateTime(move.movedAt)],
    ['Moved by', nameOf(move.movedByUserId)],
    ['Note (staff only)', move.note ?? '-'],
  ];
  return (
    <Stack>
      <Table variant="vertical" withTableBorder>
        <Table.Tbody>
          {rows.map(([name, value]) => (
            <Table.Tr key={name}>
              <Table.Th w={180}>{name}</Table.Th>
              <Table.Td>
                <Wrap>{value}</Wrap>
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      {move.units.length > 0 && (
        <>
          <Title order={3}>Units</Title>
          <Group gap="xs" role="group" aria-label="Units">
            {move.units.map((unit) => (
              <Button
                key={unit.unitId}
                component={Link}
                to={`${STAFF_UNITS_PATH}/${unit.unitId}`}
                variant="default"
                ff="monospace"
              >
                {unit.barcode}
              </Button>
            ))}
          </Group>
        </>
      )}
      <Text size="sm">A wrong move is corrected by moving the stock back.</Text>
      <Group>
        <Button
          component={Link}
          to={moveFromPath(move.productId, move.fromLocationId)}
          variant="default"
        >
          Move more from {move.fromLocationCode ?? 'the source'}
        </Button>
        <Button component={Link} to={NEW_MOVE_PATH} variant="default">
          Move other stock
        </Button>
      </Group>
    </Stack>
  );
}

function Loaded({ moveId }: { moveId: string }) {
  const move = useStockMove(moveId);
  if (move.data) return <Move move={move.data} />;
  if (move.error)
    return <ErrorState message={errorMessage(move.error)} onRetry={() => void move.refetch()} />;
  return <LoadingState />;
}

export function MoveDetailPage() {
  const { moveId = '' } = useParams();
  return (
    <Stack maw={960}>
      <Group justify="space-between">
        <Title order={2}>Stock move</Title>
        <Button component={Link} to={MOVES_PATH} variant="default">
          All stock moves
        </Button>
      </Group>
      {isUuid(moveId) ? (
        <Loaded moveId={moveId} />
      ) : (
        <Alert color="red" role="alert" title="This address is not valid">
          Choose the move in the list.
        </Alert>
      )}
    </Stack>
  );
}
