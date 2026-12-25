import type { components } from '../api/generated/attachment-service';

export type Attachment = components['schemas']['AttachmentResponse'];
export type UploaderRole = Attachment['uploadedByRole'];
