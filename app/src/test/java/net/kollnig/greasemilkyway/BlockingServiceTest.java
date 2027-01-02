package net.kollnig.greasemilkyway;

import android.content.Intent;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;

import net.kollnig.distractionlib.FilterRule;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
public class BlockingServiceTest {
    public static class TestService extends DistractionControlService {
        final WindowManager windows = mock(WindowManager.class);
        AccessibilityNodeInfo root;
        String enabledRow;

        @Override public Object getSystemService(String name) {
            return WINDOW_SERVICE.equals(name) ? windows : super.getSystemService(name);
        }

        @Override public AccessibilityNodeInfo getRootInActiveWindow() {
            return root;
        }

        @Override protected List<FilterRule> loadRules() {
            List<FilterRule> rules = super.loadRules();
            for (FilterRule rule : rules) rule.enabled = enabledRow.equals(rule.description);
            return rules;
        }

        void connect(String pkg, String row, AccessibilityNodeInfo tree) {
            root = tree;
            when(root.getPackageName()).thenReturn(pkg);
            enabledRow = row;
            onServiceConnected();
            reevaluateBlockingState();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
        }
    }

    private TestService service;
    private final List<Rect> overlays = new ArrayList<>();

    @Before public void setUp() {
        service = Robolectric.buildService(TestService.class).create().get();
        doAnswer(call -> {
            WindowManager.LayoutParams p = call.getArgument(1);
            overlays.add(new Rect(p.x, p.y, p.x + p.width, p.y + p.height));
            return null;
        }).when(service.windows).addView(any(View.class), any(WindowManager.LayoutParams.class));
    }

    @After public void tearDown() {
        service.onDestroy();
    }

    private static AccessibilityNodeInfo node(String type, int top, int bottom,
                                               AccessibilityNodeInfo... children) {
        AccessibilityNodeInfo n = mock(AccessibilityNodeInfo.class);
        when(n.getClassName()).thenReturn(type);
        when(n.isVisibleToUser()).thenReturn(true);
        when(n.getChildCount()).thenReturn(children.length);
        for (int i = 0; i < children.length; i++) when(n.getChild(i)).thenReturn(children[i]);
        doAnswer(call -> {
            call.<Rect>getArgument(0).set(0, top, 1080, bottom);
            return null;
        }).when(n).getBoundsInScreen(any(Rect.class));
        return n;
    }

    @Test public void channelsLeaveStatusRowsAndSectionHeadersAlone() {
        AccessibilityNodeInfo title = node("android.widget.TextView", 20, 70);
        when(title.getViewIdResourceName()).thenReturn("com.whatsapp:id/header_textview");
        AccessibilityNodeInfo list = node("androidx.recyclerview.widget.RecyclerView", 0, 600,
                node("android.view.ViewGroup", 0, 80, title),
                node("android.widget.RelativeLayout", 80, 320),
                node("android.view.ViewGroup", 320, 600));
        AccessibilityNodeInfo root = node("android.widget.FrameLayout", 0, 600,
                node("androidx.viewpager.widget.ViewPager", 0, 600, list));
        when(root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/updates_list"))
                .thenReturn(Collections.singletonList(list));
        service.connect("com.whatsapp", "Hide channels", root);
        assertEquals(Collections.singletonList(new Rect(0, 320, 1080, 600)), overlays);
    }

    @Test public void legacyChannelLayoutStillMatches() {
        AccessibilityNodeInfo list = node("androidx.recyclerview.widget.RecyclerView", 0, 600,
                node("android.widget.RelativeLayout", 80, 320));
        service.connect("com.whatsapp", "Hide channels",
                node("android.widget.FrameLayout", 0, 600,
                node("androidx.viewpager.widget.ViewPager", 0, 600, list)));
        assertEquals(Collections.singletonList(new Rect(0, 80, 1080, 320)), overlays);
    }

    private void linkedInFeed(boolean selected, boolean barVisible) {
        org.junit.Assume.assumeTrue(new ServiceConfig(service).getRules().stream()
                .anyMatch(rule -> "com.linkedin.android".equals(rule.packageName)));
        AccessibilityNodeInfo root = node("android.widget.FrameLayout", 0, 2424);
        AccessibilityNodeInfo feed = node("android.view.View", 289, 2424);
        AccessibilityNodeInfo tab = node("android.view.View", 2235, 2361);
        AccessibilityNodeInfo bar = node("android.view.ViewGroup", 2232, 2424);
        when(tab.isSelected()).thenReturn(selected);
        when(bar.isVisibleToUser()).thenReturn(barVisible);
        when(root.findAccessibilityNodeInfosByViewId("com.linkedin.android:id/sdui_compose_view"))
                .thenReturn(Collections.singletonList(feed));
        when(root.findAccessibilityNodeInfosByViewId("com.linkedin.android:id/tab_feed"))
                .thenReturn(Collections.singletonList(tab));
        when(root.findAccessibilityNodeInfosByViewId("com.linkedin.android:id/home_bottom_bar"))
                .thenReturn(Collections.singletonList(bar));
        service.connect("com.linkedin.android", "Hide feed item", root);
    }

    @Test public void linkedInFeedStopsAboveNavigation() {
        linkedInFeed(true, true);
        assertEquals(Collections.singletonList(new Rect(0, 289, 1080, 2232)), overlays);
    }

    @Test public void otherLinkedInTabsCanReuseTheFeedContainer() {
        linkedInFeed(false, true);
        assertEquals(Collections.emptyList(), overlays);
    }

    @Test public void missingNavigationBoundaryDoesNotCoverTheWholeWindow() {
        linkedInFeed(true, false);
        assertEquals(Collections.emptyList(), overlays);
    }

    private void openPicker() {
        AccessibilityNodeInfo root = node("android.widget.FrameLayout", 0, 600);
        AccessibilityNodeInfo button = node("android.widget.Button", 400, 500);
        when(root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/extended_mini_fab"))
                .thenReturn(Collections.singletonList(button));
        service.connect("com.whatsapp", "Hide AI button", root);
        assertEquals(Collections.singletonList(new Rect(0, 400, 1080, 500)), overlays);
        service.startPickerMode();
        shadowOf(Looper.getMainLooper()).idle();
        overlays.clear();
    }

    @Test public void closingPickerRestoresBlockingWithoutAnotherEvent() {
        openPicker();
        service.stopPickerMode();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
        assertEquals(Collections.singletonList(new Rect(0, 400, 1080, 500)), overlays);
    }

    @Test public void closingPickerDoesNotRestoreOverlaysOverAnotherApp() {
        openPicker();
        service.stopPickerMode();
        when(service.root.getPackageName()).thenReturn("com.example.other");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
        assertEquals(Collections.emptyList(), overlays);
    }

    @Test public void closingPickerWhileScreenIsOffDoesNotResumeBlocking() {
        openPicker();
        service.sendBroadcast(new Intent(Intent.ACTION_SCREEN_OFF));
        shadowOf(Looper.getMainLooper()).idle();
        service.stopPickerMode();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
        assertEquals(Collections.emptyList(), overlays);
    }
}
