// A partial range must never appear as a complete offline item. Some proxies
// send 206 even for a full file, in which case Content-Range proves its extent.
export function expectedAudioBytes(response: Response): number | null {
  const { headers, status } = response;
  if (
    !response.body ||
    /^(text\/|image\/|application\/([\w.-]+\+)?(json|xml))/i.test(
      headers.get("content-type") || "",
    )
  )
    return null;
  if (status === 206) {
    const match = /^bytes 0-(\d+)\/(\d+)$/i.exec(
      headers.get("content-range") || "",
    );
    if (!match || Number(match[1]) + 1 !== Number(match[2])) return null;
    return Number(match[2]);
  }
  if (status !== 200) return null;
  return headers.get("content-encoding")
    ? 0
    : Number(headers.get("content-length")) || 0;
}
export function completeAudio(
  expected: number,
  received: number,
  written: number,
) {
  return (
    received > 0 && received === written && (!expected || expected === received)
  );
}
