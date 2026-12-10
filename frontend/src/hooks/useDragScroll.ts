import { useCallback, useRef } from 'react';

/** How far the mouse must move before a press becomes a drag rather than a click. */
const DRAG_THRESHOLD_PX = 6;

/**
 * Lets a horizontal row be scrolled by clicking and dragging with a mouse,
 * the way it already scrolls with a finger or a trackpad.
 *
 * Touch and pen are left to the browser's own scrolling. A press that turns
 * into a drag swallows the click that follows, so letting go over a card
 * doesn't open it; the row's snap points are suspended mid-drag so it doesn't
 * fight the hand, and native link/image dragging is turned off for the row.
 */
export function useDragScroll<T extends HTMLElement>() {
  const cleanup = useRef<(() => void) | null>(null);

  // A callback ref, so it attaches whenever the row appears — rows usually
  // render after their data loads, long after the component first mounts.
  return useCallback((el: T | null) => {
    cleanup.current?.();
    cleanup.current = null;
    if (!el) return;
    let down = false;
    let moved = false;
    let startX = 0;
    let startLeft = 0;

    const onDown = (event: PointerEvent) => {
      if (event.pointerType !== 'mouse' || event.button !== 0) return;
      down = true;
      moved = false;
      startX = event.clientX;
      startLeft = el.scrollLeft;
    };
    const onMove = (event: PointerEvent) => {
      if (!down) return;
      const dx = event.clientX - startX;
      if (!moved && Math.abs(dx) > DRAG_THRESHOLD_PX) {
        moved = true;
        el.style.scrollSnapType = 'none';
        el.style.cursor = 'grabbing';
        document.body.style.userSelect = 'none';
      }
      if (moved) el.scrollLeft = startLeft - dx;
    };
    const onUp = () => {
      if (!down) return;
      down = false;
      el.style.cursor = '';
      document.body.style.userSelect = '';
      // Put snapping back after the browser has had its click.
      window.setTimeout(() => { el.style.scrollSnapType = ''; }, 0);
    };
    const onClick = (event: MouseEvent) => {
      if (!moved) return;
      event.preventDefault();
      event.stopPropagation();
      moved = false;
    };
    const onDragStart = (event: DragEvent) => event.preventDefault();

    el.addEventListener('pointerdown', onDown);
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
    el.addEventListener('click', onClick, true);
    el.addEventListener('dragstart', onDragStart);
    cleanup.current = () => {
      el.removeEventListener('pointerdown', onDown);
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      el.removeEventListener('click', onClick, true);
      el.removeEventListener('dragstart', onDragStart);
    };
  }, []);
}
