import { Button, Group, Loader, Stack, Text, UnstyledButton } from '@mantine/core';
import { useState, type ReactNode } from 'react';
import { ApiError } from '../api/problem';
import { errorMessage } from '../api/problemMessages';
import { useAttachment, useAttachmentContent } from './api';
import classes from './attachments.module.css';
import { FileImage } from './FileImage';
import { ImageViewer } from './ImageViewer';
import { displayName, IMAGE_TYPES, uploaderLabel } from './rules';
import { saveFile } from './saveFile';
import type { Attachment } from './types';
import { useSeen } from './useSeen';

function problemText(error: unknown): string {
  return error instanceof ApiError && error.httpStatus === 404
    ? 'This file is not available.'
    : errorMessage(error);
}

function Picture({ file, name }: { file: Attachment; name: string }) {
  const content = useAttachmentContent(file.id, true);
  const [open, setOpen] = useState(false);
  const image = content.data && IMAGE_TYPES.includes(content.data.type) ? content.data : undefined;

  if (image) {
    return (
      <>
        <UnstyledButton
          className={classes.preview}
          aria-label={`Open ${name}`}
          onClick={() => setOpen(true)}
        >
          <FileImage blob={image} alt="" className={classes.thumbnail} />
        </UnstyledButton>
        <ImageViewer image={open ? image : undefined} name={name} onClose={() => setOpen(false)} />
      </>
    );
  }
  return (
    <div className={classes.preview}>
      {content.isFetching ? (
        <Loader size="sm" aria-label={`Loading ${name}`} />
      ) : content.error ? (
        <Stack gap="xs" align="center" role="alert">
          <Text size="sm">{problemText(content.error)}</Text>
          <Button
            variant="default"
            aria-label={`Load ${name} again`}
            onClick={() => void content.refetch()}
          >
            Try again
          </Button>
        </Stack>
      ) : (
        <Text size="sm">No preview</Text>
      )}
    </div>
  );
}

/** A file that is saved rather than shown, read when asked for. */
function Download({
  file,
  name,
  children,
}: {
  file: Attachment;
  name: string;
  /** What is known about the file, above the button. */
  children: ReactNode;
}) {
  const content = useAttachmentContent(file.id, false);
  return (
    <>
      <div className={classes.preview}>
        <Text fw={700}>PDF</Text>
      </div>
      {children}
      <Button
        variant="default"
        loading={content.isFetching}
        aria-label={`Download ${name}`}
        onClick={() =>
          void content.refetch().then(({ data }) => {
            if (data) saveFile(data, file.fileName);
          })
        }
      >
        Download
      </Button>
      {content.error && !content.isFetching && (
        <Text size="sm" c="red" role="alert">
          {problemText(content.error)}
        </Text>
      )}
    </>
  );
}

function Item({ id, position }: { id: string; position: number }) {
  const [ref, seen] = useSeen();
  const query = useAttachment(id, seen);
  const file = query.data;
  const name = file ? displayName(file.fileName) : `File ${position}`;
  const about = file && (
    <>
      <Text size="sm" className={classes.name}>
        {name}
      </Text>
      <Text size="sm" c="dimmed">
        Uploaded by: {uploaderLabel(file.uploadedByRole)}
      </Text>
    </>
  );
  return (
    <Stack ref={ref} gap="xs" className={classes.tile} role="listitem" aria-label={name}>
      {file ? (
        IMAGE_TYPES.includes(file.contentType) ? (
          <>
            <Picture file={file} name={name} />
            {about}
          </>
        ) : (
          <Download file={file} name={name}>
            {about}
          </Download>
        )
      ) : query.error && !query.isFetching ? (
        <Stack gap="xs" role="alert">
          <Text size="sm">
            {name}: {problemText(query.error)}
          </Text>
          <Button
            variant="default"
            aria-label={`Load ${name} again`}
            onClick={() => void query.refetch()}
          >
            Try again
          </Button>
        </Stack>
      ) : (
        <div className={classes.preview}>
          <Loader size="sm" aria-label={`Loading ${name}`} />
        </div>
      )}
    </Stack>
  );
}

/** The files a record refers to, by their IDs, with an authenticated download. */
export function AttachmentGallery({ ids, label }: { ids: readonly string[]; label: string }) {
  if (ids.length === 0) return null;
  return (
    <Group align="flex-start" role="list" aria-label={label}>
      {ids.map((id, index) => (
        <Item key={id} id={id} position={index + 1} />
      ))}
    </Group>
  );
}
