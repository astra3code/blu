// Reserve vertical movement for scrolling and the drag handle for sorting.
export function beginSwipe(e: PointerEvent, commit: (left: boolean) => void) {
  if (
    !e.isPrimary ||
    e.pointerType === "mouse" ||
    (e.target as Element).closest(
      "input,button:not(.open-player),select,.ri-draggable",
    )
  )
    return;
  const row = e.currentTarget as HTMLElement;
  const startX = e.clientX,
    startY = e.clientY;
  let moved = false;
  const clean = () => {
    row.removeEventListener("pointermove", move);
    row.removeEventListener("pointerup", finish);
    row.removeEventListener("pointercancel", clean);
    row.style.removeProperty("--swipe");
  };
  const move = (event: PointerEvent) => {
    const x = event.clientX - startX,
      y = event.clientY - startY;
    if (!moved && Math.abs(y) > 12 && Math.abs(y) > Math.abs(x)) return clean();
    if (Math.abs(x) < 12 && !moved) return;
    moved = true;
    row.style.setProperty("--swipe", Math.max(-68, Math.min(x, 68)) + "px");
  };
  const finish = (event: PointerEvent) => {
    clean();
    if (!moved) return;
    const prevent = (click: MouseEvent) => {
      click.preventDefault();
      click.stopImmediatePropagation();
    };
    row.addEventListener("click", prevent, { once: true, capture: true });
    setTimeout(() => row.removeEventListener("click", prevent, true), 350);
    const x = event.clientX - startX;
    if (
      Math.abs(x) >= 65 &&
      Math.abs(x) > Math.abs(event.clientY - startY) * 1.7
    )
      commit(x < 0);
  };
  row.addEventListener("pointermove", move);
  row.addEventListener("pointerup", finish);
  row.addEventListener("pointercancel", clean);
}
