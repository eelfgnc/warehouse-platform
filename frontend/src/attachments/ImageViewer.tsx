import { Button, Group, Modal, Stack } from '@mantine/core';
import classes from './attachments.module.css';
import { FileImage } from './FileImage';
import { saveFile } from './saveFile';

/** One picture, large. */
export function ImageViewer({
  image,
  name,
  onClose,
}: {
  /** Undefined: closed. */
  image: Blob | undefined;
  name: string;
  onClose: () => void;
}) {
  return (
    <Modal
      opened={image !== undefined}
      onClose={onClose}
      size="xl"
      title={<span className={classes.name}>{name}</span>}
      closeButtonProps={{ 'aria-label': 'Close' }}
    >
      {image && (
        <Stack>
          <FileImage blob={image} alt={name} className={classes.full} />
          <Group justify="flex-end">
            <Button variant="default" onClick={() => saveFile(image, name)}>
              Download
            </Button>
          </Group>
        </Stack>
      )}
    </Modal>
  );
}
