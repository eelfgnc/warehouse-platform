import {
  Alert,
  Button,
  FileButton,
  Group,
  Loader,
  Stack,
  Text,
  UnstyledButton,
} from '@mantine/core';
import { useRef, useState } from 'react';
import { useTouchMode } from '../auth/areaPath';
import classes from './attachments.module.css';
import { FileImage } from './FileImage';
import { ImageViewer } from './ImageViewer';
import { FILE_TYPES, IMAGE_TYPES } from './rules';
import type { AttachmentUploads, Upload } from './useAttachmentUploads';

interface Props {
  uploads: AttachmentUploads;
  group: string;
  /** Names the group for the reader, e.g. "Photos of line 1". */
  label: string;
  /** While the form is being sent. */
  disabled?: boolean;
  error?: string;
}

function Tile({
  item,
  uploads,
  disabled,
  onOpen,
}: {
  item: Upload;
  uploads: AttachmentUploads;
  disabled: boolean;
  onOpen: () => void;
}) {
  const problem = item.invalid
    ? 'This file is not available any more. Remove it and add it again.'
    : item.error;
  return (
    <Stack gap="xs" className={classes.tile} role="listitem" aria-label={item.name}>
      {IMAGE_TYPES.includes(item.file.type) ? (
        <UnstyledButton
          className={classes.preview}
          aria-label={`Open ${item.name}`}
          onClick={onOpen}
        >
          <FileImage blob={item.file} alt="" className={classes.thumbnail} />
        </UnstyledButton>
      ) : (
        <div className={classes.preview}>
          <Text fw={700}>PDF</Text>
        </div>
      )}
      <Text size="sm" className={classes.name}>
        {item.name}
      </Text>
      {item.state === 'uploading' && (
        <Group gap="xs" role="status">
          <Loader size="xs" />
          <Text size="sm">Uploading...</Text>
        </Group>
      )}
      {problem && (
        <Text size="sm" c="red" role="alert">
          {problem}
        </Text>
      )}
      {item.state === 'failed' && item.retryable && (
        <Button
          variant="default"
          disabled={disabled}
          aria-label={`Retry ${item.name}`}
          onClick={() => uploads.retry(item.key)}
        >
          Retry
        </Button>
      )}
      <Button
        variant="default"
        disabled={disabled}
        aria-label={`${item.state === 'uploading' ? 'Cancel' : 'Remove'} ${item.name}`}
        onClick={() => uploads.remove(item.key)}
      >
        {item.state === 'uploading' ? 'Cancel' : 'Remove'}
      </Button>
    </Stack>
  );
}

/** Choosing, previewing and removing the photos and PDFs of a form that is not sent yet. */
export function AttachmentUploader({ uploads, group, label, disabled = false, error }: Props) {
  const touch = useTouchMode();
  const [refused, setRefused] = useState<string[]>([]);
  const [viewed, setViewed] = useState<Upload>();
  const resetFiles = useRef<() => void>(null);
  const resetCamera = useRef<() => void>(null);
  const items = uploads.of(group);
  const full = items.length >= uploads.max;

  const add = (files: File[], reset: (() => void) | null) => {
    if (files.length) setRefused(uploads.add(group, files));
    // so that the same file can be chosen again
    reset?.();
  };

  return (
    <Stack gap="xs" role="group" aria-label={label}>
      <Text fw={600}>{label}</Text>
      <Text size="sm" c="dimmed">
        Optional. JPEG, PNG, WebP or PDF, up to 10 MiB each. {items.length} of {uploads.max} added.
      </Text>
      {items.length > 0 && (
        <Group align="flex-start" role="list">
          {items.map((item) => (
            <Tile
              key={item.key}
              item={item}
              uploads={uploads}
              disabled={disabled}
              onOpen={() => setViewed(item)}
            />
          ))}
        </Group>
      )}
      <Group>
        {/* the camera of a tablet; `capture` would take the choice of files away from the other button */}
        {touch && (
          <FileButton
            accept="image/jpeg"
            capture="environment"
            resetRef={resetCamera}
            onChange={(file) => add(file ? [file] : [], resetCamera.current)}
          >
            {(props) => (
              <Button
                {...props}
                variant="default"
                disabled={disabled || full}
                aria-label={`Take photo: ${label}`}
              >
                Take photo
              </Button>
            )}
          </FileButton>
        )}
        <FileButton
          multiple
          accept={FILE_TYPES.join(',')}
          resetRef={resetFiles}
          onChange={(files) => add(files, resetFiles.current)}
        >
          {(props) => (
            <Button
              {...props}
              variant="default"
              disabled={disabled || full}
              aria-label={`Add files: ${label}`}
            >
              Add files
            </Button>
          )}
        </FileButton>
      </Group>
      {refused.length > 0 && (
        <Alert color="red" role="alert" title="Not added">
          <Stack gap="xs">
            {refused.map((message) => (
              <span key={message} className={classes.name}>
                {message}
              </span>
            ))}
          </Stack>
        </Alert>
      )}
      {error && (
        <Text c="red" role="alert">
          {error}
        </Text>
      )}
      <ImageViewer
        image={viewed?.file}
        name={viewed?.name ?? ''}
        onClose={() => setViewed(undefined)}
      />
    </Stack>
  );
}
