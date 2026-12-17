// All library styles are imported as CSS layers (`*.layer.css`), in this order, so the table's
// rules (layer `mantine-datatable`) are not overridden by unlayered core rules, while the app's
// own CSS modules (unlayered) still win over both.
import '@mantine/core/styles.layer.css';
import '@mantine/notifications/styles.layer.css';
import 'mantine-datatable/styles.layer.css';
