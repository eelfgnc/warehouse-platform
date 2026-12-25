import {
  ActionIcon,
  Button,
  Checkbox,
  createTheme,
  MultiSelect,
  NumberInput,
  PasswordInput,
  Radio,
  Select,
  Textarea,
  TextInput,
} from '@mantine/core';

import classes from './theme.module.css';

const touchClassNames = { body: classes.touchBody, label: classes.touchLabel };

// Single theme definition (ADR-0016): no per-screen colors or inline style overrides.
export const theme = createTheme({
  primaryColor: 'blue',
  defaultRadius: 'md',
  fontFamily: 'system-ui, -apple-system, "Segoe UI", Roboto, sans-serif',
});

/**
 * Warehouse screens default to size `lg` (ADR-0016). In Mantine 9 `lg` gives buttons and inputs
 * a height of 50 px. Action icons need `xl` (44 px; `lg` is only 34 px), and checkboxes/radios
 * (30 px at `lg`) get a 44 px row through the shared CSS module. Primary task actions should be at
 * least 48 px high (Button `lg` is 50 px). Controls that Mantine draws inside other components (clear
 * and close buttons, pill removers) are enlarged in the CSS module.
 */
export const warehouseTheme = createTheme({
  components: {
    Button: Button.extend({ defaultProps: { size: 'lg' } }),
    ActionIcon: ActionIcon.extend({ defaultProps: { size: 'xl' } }),
    TextInput: TextInput.extend({ defaultProps: { size: 'lg' } }),
    PasswordInput: PasswordInput.extend({ defaultProps: { size: 'lg' } }),
    NumberInput: NumberInput.extend({ defaultProps: { size: 'lg' } }),
    Textarea: Textarea.extend({ defaultProps: { size: 'lg' } }),
    Select: Select.extend({ defaultProps: { size: 'lg' } }),
    MultiSelect: MultiSelect.extend({ defaultProps: { size: 'lg' } }),
    Checkbox: Checkbox.extend({ defaultProps: { size: 'lg' }, classNames: touchClassNames }),
    Radio: Radio.extend({ defaultProps: { size: 'lg' }, classNames: touchClassNames }),
  },
});
