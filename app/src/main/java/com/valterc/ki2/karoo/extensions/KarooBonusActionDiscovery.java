package com.valterc.ki2.karoo.extensions;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.valterc.ki2.R;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import timber.log.Timber;

public final class KarooBonusActionDiscovery {

    public static final String ACTION_KAROO_EXTENSION = "io.hammerhead.karooext.KAROO_EXTENSION";
    public static final String META_DATA_EXTENSION_INFO = "io.hammerhead.karooext.EXTENSION_INFO";

    public static final String LIGHT_ON_KAROO_PACKAGE = "io.github.JaJaJim.lightonkaroo";
    public static final String LIGHT_ON_ACTION_TOGGLE = "io.github.JaJaJim.lightonkaroo.TOGGLE_LIGHTS";
    public static final String LIGHT_ON_ACTION_PRIMARY = "io.github.JaJaJim.lightonkaroo.TOGGLE_LIGHTS_LEFT";
    public static final String LIGHT_ON_ACTION_SECONDARY = "io.github.JaJaJim.lightonkaroo.TOGGLE_LIGHTS_RIGHT";

    private static final Set<String> ALLOWED_BROADCAST_ACTIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            LIGHT_ON_ACTION_TOGGLE,
            LIGHT_ON_ACTION_PRIMARY,
            LIGHT_ON_ACTION_SECONDARY
    )));

    private static final int MAX_ACTIONS_PER_EXTENSION = 20;
    private static final int MAX_LABEL_LENGTH = 60;
    private static final long CACHE_TTL_MS = 30_000L;

    private static final ExecutorService DISCOVERY_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final Object CACHE_LOCK = new Object();
    private static List<DiscoveredExtensionAction> cachedActions;
    private static long cacheTimestampMs;

    private KarooBonusActionDiscovery() {
    }

    public static final class DiscoveredExtensionAction {
        private final String entryLabel;
        private final String payloadValue;
        private final boolean broadcastAction;

        public DiscoveredExtensionAction(
                @NonNull String entryLabel,
                @NonNull String payloadValue,
                boolean broadcastAction) {
            this.entryLabel = entryLabel;
            this.payloadValue = payloadValue;
            this.broadcastAction = broadcastAction;
        }

        @NonNull
        public String getEntryLabel() {
            return entryLabel;
        }

        @NonNull
        public String getPayloadValue() {
            return payloadValue;
        }

        public boolean isBroadcastAction() {
            return broadcastAction;
        }
    }

    public static boolean isAllowedBroadcastAction(@Nullable String intentAction) {
        return intentAction != null && ALLOWED_BROADCAST_ACTIONS.contains(intentAction);
    }

    public static void invalidateCache() {
        synchronized (CACHE_LOCK) {
            cachedActions = null;
            cacheTimestampMs = 0L;
        }
    }

    public static void discoverActionsAsync(
            @NonNull Context context,
            @NonNull Consumer<List<DiscoveredExtensionAction>> callback) {
        Context appContext = context.getApplicationContext();
        DISCOVERY_EXECUTOR.execute(() -> {
            List<DiscoveredExtensionAction> actions = discoverActions(appContext);
            MAIN_HANDLER.post(() -> callback.accept(actions));
        });
    }

    @NonNull
    public static List<DiscoveredExtensionAction> discoverActions(@NonNull Context context) {
        long now = System.currentTimeMillis();
        synchronized (CACHE_LOCK) {
            if (cachedActions != null && (now - cacheTimestampMs) < CACHE_TTL_MS) {
                return cachedActions;
            }
        }

        List<DiscoveredExtensionAction> discovered = new ArrayList<>();
        PackageManager pm = context.getPackageManager();

        try {
            Intent queryIntent = new Intent(ACTION_KAROO_EXTENSION);
            List<ResolveInfo> services = queryExtensionServices(pm, queryIntent);

            for (ResolveInfo resolveInfo : services) {
                ServiceInfo serviceInfo = resolveInfo.serviceInfo;
                if (serviceInfo == null
                        || !serviceInfo.exported
                        || !serviceInfo.enabled
                        || context.getPackageName().equals(serviceInfo.packageName)) {
                    continue;
                }

                if (serviceInfo.metaData == null) {
                    continue;
                }

                int xmlResId = serviceInfo.metaData.getInt(META_DATA_EXTENSION_INFO, 0);
                if (xmlResId == 0) {
                    continue;
                }

                parseExtensionXml(pm, serviceInfo, xmlResId, discovered);
            }
        } catch (Exception e) {
            Timber.w(e, "Unable to query installed Karoo extensions for BonusActions");
        }

        if (isPackageInstalled(pm, LIGHT_ON_KAROO_PACKAGE)) {
            discovered.add(new DiscoveredExtensionAction(
                    context.getString(R.string.text_lightonkaroo_primary_toggle),
                    LIGHT_ON_ACTION_PRIMARY,
                    true));
            discovered.add(new DiscoveredExtensionAction(
                    context.getString(R.string.text_lightonkaroo_secondary_toggle),
                    LIGHT_ON_ACTION_SECONDARY,
                    true));
        }

        List<DiscoveredExtensionAction> immutable = Collections.unmodifiableList(discovered);
        synchronized (CACHE_LOCK) {
            cachedActions = immutable;
            cacheTimestampMs = System.currentTimeMillis();
        }
        return immutable;
    }

    @SuppressWarnings("deprecation")
    @NonNull
    private static List<ResolveInfo> queryExtensionServices(@NonNull PackageManager pm, @NonNull Intent queryIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return pm.queryIntentServices(queryIntent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA));
        }
        return pm.queryIntentServices(queryIntent, PackageManager.GET_META_DATA);
    }

    public static boolean isLightOnKarooInstalled(@NonNull Context context) {
        return isPackageInstalled(context.getPackageManager(), LIGHT_ON_KAROO_PACKAGE);
    }

    @SuppressWarnings("deprecation")
    private static boolean isPackageInstalled(@NonNull PackageManager pm, @NonNull String packageName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0));
            } else {
                pm.getPackageInfo(packageName, 0);
            }
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static void parseExtensionXml(
            @NonNull PackageManager pm,
            @NonNull ServiceInfo serviceInfo,
            int xmlResId,
            @NonNull List<DiscoveredExtensionAction> outActions) {
        try {
            Resources extResources = pm.getResourcesForApplication(serviceInfo.applicationInfo);
            CharSequence fallbackAppLabel = serviceInfo.applicationInfo.loadLabel(pm);
            String extensionName = truncate(fallbackAppLabel != null ? fallbackAppLabel.toString().trim() : serviceInfo.packageName);
            ComponentName componentName = new ComponentName(serviceInfo.packageName, serviceInfo.name);
            int addedCount = 0;

            XmlResourceParser parser = extResources.getXml(xmlResId);
            try {
                int eventType = parser.getEventType();
                while (eventType != XmlPullParser.END_DOCUMENT && addedCount < MAX_ACTIONS_PER_EXTENSION) {
                    if (eventType == XmlPullParser.START_TAG) {
                        String tagName = parser.getName();
                        if ("ExtensionInfo".equals(tagName)) {
                            String parsedDisplayName = resolveXmlAttributeString(extResources, parser, "displayName");
                            if (parsedDisplayName != null && !parsedDisplayName.isEmpty()) {
                                extensionName = truncate(parsedDisplayName);
                            }
                        } else if ("BonusAction".equals(tagName)) {
                            String actionId = resolveXmlAttributeString(extResources, parser, "actionId");
                            String displayName = resolveXmlAttributeString(extResources, parser, "displayName");
                            if (actionId != null && !actionId.isEmpty()) {
                                String actionTitle = truncate((displayName != null && !displayName.isEmpty()) ? displayName : actionId);
                                String label = extensionName + ": " + actionTitle + " [" + serviceInfo.packageName + "]";
                                String payload = componentName.flattenToShortString() + ":" + actionId;
                                outActions.add(new DiscoveredExtensionAction(label, payload, false));
                                addedCount++;
                            }
                        }
                    }
                    eventType = parser.next();
                }
            } finally {
                parser.close();
            }
        } catch (Exception e) {
            Timber.w(e, "Unable to parse EXTENSION_INFO XML for %s/%s", serviceInfo.packageName, serviceInfo.name);
        }
    }

    @NonNull
    private static String truncate(@NonNull String value) {
        if (value.length() <= MAX_LABEL_LENGTH) {
            return value;
        }
        return value.substring(0, MAX_LABEL_LENGTH - 1) + "\u2026";
    }

    @Nullable
    private static String resolveXmlAttributeString(
            @NonNull Resources resources,
            @NonNull XmlResourceParser parser,
            @NonNull String attributeName) {
        for (int i = 0; i < parser.getAttributeCount(); i++) {
            if (attributeName.equals(parser.getAttributeName(i))) {
                int resId = parser.getAttributeResourceValue(i, 0);
                if (resId != 0) {
                    try {
                        return resources.getString(resId).trim();
                    } catch (Resources.NotFoundException ignored) {
                        // Fall back to raw attribute value
                    }
                }
                String raw = parser.getAttributeValue(i);
                return raw != null ? raw.trim() : null;
            }
        }
        return null;
    }
}
