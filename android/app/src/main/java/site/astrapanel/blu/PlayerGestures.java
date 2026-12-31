package site.astrapanel.blu;

import android.animation.ValueAnimator;
import android.view.*;
import java.util.function.IntConsumer;

final class PlayerGestures implements View.OnTouchListener {
  private final IntConsumer skip;
  private final Runnable vertical;
  private final boolean expand;
  private float originX, originY;
  private boolean horizontal;

  PlayerGestures(IntConsumer skip, Runnable vertical, boolean expand) {
    this.skip = skip;
    this.vertical = vertical;
    this.expand = expand;
  }

  static int action(float x, float y, boolean expand) {
    if (Math.abs(x) >= 60 && Math.abs(x) > 1.65f * Math.abs(y)) return x < 0 ? 1 : -1;
    if ((expand ? -y : y) >= 70 && Math.abs(y) > 1.65f * Math.abs(x)) return 2;
    return 0;
  }

  @Override
  public boolean onTouch(View view, MotionEvent event) {
    float scale = view.getResources().getDisplayMetrics().density;
    float x = (event.getRawX() - originX) / scale, y = (event.getRawY() - originY) / scale;
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        originX = event.getRawX();
        originY = event.getRawY();
        horizontal = false;
        view.animate().cancel();
        view.setTranslationX(0);
        view.getParent().requestDisallowInterceptTouchEvent(true);
        return true;
      case MotionEvent.ACTION_MOVE:
        if (Math.abs(x) > 12 && Math.abs(x) > 1.65f * Math.abs(y)) horizontal = true;
        if (!horizontal && y < -14 && !expand) {
          view.getParent().requestDisallowInterceptTouchEvent(false);
        }
        if (horizontal && ValueAnimator.areAnimatorsEnabled())
          view.setTranslationX(Math.max(-56, Math.min(x * .5f, 56)) * scale);
        return true;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        view.getParent().requestDisallowInterceptTouchEvent(false);
        if (ValueAnimator.areAnimatorsEnabled())
          view.animate().translationX(0).setDuration(160).start();
        else view.setTranslationX(0);
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
          int gesture = action(x, y, expand);
          if (gesture == 2) vertical.run();
          else if (gesture != 0) skip.accept(gesture);
          else if (Math.abs(x) < 10 && Math.abs(y) < 10) view.performClick();
        }
        return true;
      default:
        return true;
    }
  }
}
