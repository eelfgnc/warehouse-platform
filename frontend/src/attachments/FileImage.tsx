import { useCallback } from 'react';

/**
 * A picture from bytes the app holds, with an object URL that lives as long as the element. Only
 * callers that have checked the type against `IMAGE_TYPES` use it: nothing else gets such a URL.
 */
export function FileImage({
  blob,
  alt,
  className,
}: {
  blob: Blob;
  alt: string;
  className?: string;
}) {
  const attach = useCallback(
    (image: HTMLImageElement | null) => {
      if (!image) return;
      const url = URL.createObjectURL(blob);
      image.src = url;
      return () => URL.revokeObjectURL(url);
    },
    [blob],
  );
  return <img ref={attach} alt={alt} className={className} />;
}
