import { describe, expect, it } from 'vitest';
import { taskLink } from './links';

const link = (type: Parameters<typeof taskLink>[0]['type'], status = 'ASSIGNED', canWork = true) =>
  taskLink({ type, status: status as 'ASSIGNED', sourceId: 's1' }, canWork)?.to;

describe('the screen of a task', () => {
  it('is the work screen while the task is open', () => {
    expect(link('RECEIVING')).toBe('/warehouse/inbound-shipments/s1/receive');
    expect(link('INSPECTION', 'IN_PROGRESS')).toBe('/warehouse/inbound-shipments/s1/inspect');
    expect(link('PUT_AWAY')).toBe('/warehouse/inbound-shipments/s1/put-away');
    expect(link('PICKING')).toBe('/warehouse/orders/s1/pick');
    expect(link('PACKING', 'IN_PROGRESS')).toBe('/warehouse/orders/s1/pack');
    expect(link('DISPOSAL')).toBeUndefined();
  });

  it('is the source once the task is closed, unassigned or not the work of the user', () => {
    const shipment = '/warehouse/inbound-shipments/s1';
    expect(link('RECEIVING', 'COMPLETED')).toBe(shipment);
    expect(link('INSPECTION', 'CANCELLED')).toBe(shipment);
    expect(link('PUT_AWAY', 'UNASSIGNED')).toBe(shipment);
    expect(link('RECEIVING', 'ASSIGNED', false)).toBe(shipment);
    const order = '/warehouse/orders/s1';
    expect(link('PICKING', 'COMPLETED')).toBe(order);
    expect(link('PACKING', 'CANCELLED')).toBe(order);
    expect(link('PICKING', 'UNASSIGNED')).toBe(order);
    expect(link('PACKING', 'ASSIGNED', false)).toBe(order);
  });
});
