/** Saves data as a file of the user. */
export function downloadBlob(data: BlobPart, fileName: string, type?: string) {
    const url = URL.createObjectURL(new Blob([data], type ? {type} : undefined));
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    link.click();
    URL.revokeObjectURL(url);
}
