import { Select, type SelectProps } from '@mantine/core';
import { memo, useLayoutEffect, useRef, useState } from 'react';

type Handlers = Pick<SelectProps, 'onChange' | 'onFocus' | 'onBlur'>;

/**
 * A select with many options inside a form. It keeps its options in the DOM while closed, and a
 * form hands every field new event handlers on every keystroke (#328), so it renders only when
 * what it shows changes: give `data` an identity that lasts. The options stay mounted, because the
 * keyboard needs them the moment the list opens.
 */
export function StableSelect({ onChange, onFocus, onBlur, ...shown }: SelectProps) {
  const latest = useRef<Handlers>({});
  useLayoutEffect(() => {
    latest.current = { onChange, onFocus, onBlur };
  });
  // The same functions for the life of the field, which always call the newest handlers.
  const [handlers] = useState<Handlers>(() => ({
    onChange: (value, option) => latest.current.onChange?.(value, option),
    onFocus: (event) => latest.current.onFocus?.(event),
    onBlur: (event) => latest.current.onBlur?.(event),
  }));
  return <MemoSelect {...shown} {...handlers} />;
}

const MemoSelect = memo(function MemoSelect(props: SelectProps) {
  return <Select {...props} />;
});
