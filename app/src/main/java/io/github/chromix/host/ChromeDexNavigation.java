// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.host;

import java.util.*;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.FieldReference;
import static io.github.chromix.host.ChromeDexIndex.*;

final class ChromeDexNavigation {
    private final ChromeDexIndex index;

    ChromeDexNavigation(ChromeDexIndex index) {
        this.index = index;
    }

    void discoverWarmup() {
        try {
            index.resolved.put("replace_warmup_entry", Member.of(ChromeDexWarmup.replacement(index), false));
        } catch (RuntimeException unavailable) {
            index.failures.put("replace_warmup_entry", "Navigation replacement flag unavailable");
        }
        index.resolve("contents_warm_renderer", () -> unique(index.methods("Lorg/chromium/content/browser/webcontents/WebContentsImpl;"),
                method -> instance(method) && signature(method, "V", STRING)
                        && references(method).stream().anyMatch(ref -> ref.getName().equals("isDestroyed"))
                        && references(method).stream().anyMatch(ref -> signature(ref, "V", "I", "J",
                                "Ljava/lang/Object;", "Ljava/lang/Object;"))));
    }

    void discoverTabs() {
        index.resolve("activity_tab", () -> unique(index.activityMethods(), method -> instance(method) && signature(method, TAB)
                && references(method).stream().anyMatch(ref -> ref.getReturnType().equals(MODEL))));
        index.resolve("activity_from_contents", () -> unique(index.activityMethods(), method -> !instance(method)
                && signature(method, method.getDefiningClass(), CONTENTS)
                && references(method).stream().anyMatch(ref -> signature(ref, "Landroid/app/Activity;", CONTENTS))));
        index.resolve("tab_selector", () -> unique(index.activityMethods(), method -> instance(method)
                && method.getParameterTypes().isEmpty() && method.getReturnType().startsWith("L")
                && strings(method).contains("Attempting to access TabModelSelector before initialization")));
        index.resolve("selector_model", () -> unique(index.methods(index.require("tab_selector").result()),
                method -> instance(method) && signature(method, MODEL, "Z")));
        index.resolve("selector_tab_state_initialized", this::selectorTabStateInitialized);
        index.resolveField("selector_tab_state_field", this::selectorTabStateField);
        index.resolve("selector_tab_state_getter", this::selectorTabStateGetter);
        index.resolve("tab_creator", () -> unique(index.activityMethods(), method -> instance(method)
                && method.getParameterTypes().equals(List.of("Z")) && method.getReturnType().startsWith("L")
                && strings(method).contains("Attempting to access TabCreator before initialization")));
        discoverPlusButtons();
        index.resolve("resume_created_contents", this::resumeCreatedContents);
        index.resolve("create_tab", () -> unique(index.methods(index.require("tab_creator").result()), method -> instance(method)
                && signature(method, TAB, "Lorg/chromium/content_public/browser/LoadUrlParams;", "I", TAB, "I")));
    }

    private Method selectorTabStateInitialized() {
        Set<String> selectorTypes = selectorTypes();
        Map<String, MethodReference> candidates = new LinkedHashMap<>();
        for (Method action : index.anchored("MobileMenuNewTab.BeforeTabRestore")) {
            for (MethodReference ref : index.references(action)) {
                if (isSelectorBoolean(ref, selectorTypes)) candidates.put(Member.of(ref, false).encode(), ref);
            }
        }
        if (candidates.size() != 1) {
            candidates.clear();
            try {
                Method init = unique(index.activityMethods(), method -> instance(method)
                        && strings(method).containsAll(List.of(
                        "ChromeTabbedActivity.initializeState", "no-restore-state")));
                Member load = index.require("startup_load_state");
                boolean afterLoad = false;
                for (var ins : init.getImplementation().getInstructions()) {
                    if (!(ins instanceof ReferenceInstruction reference)
                            || !(reference.getReference() instanceof MethodReference call)) continue;
                    if (afterLoad) {
                        afterLoad = false;
                        if (isSelectorBoolean(call, selectorTypes)) candidates.put(Member.of(call, false).encode(), call);
                    }
                    if (Member.of(call, false).equals(load)) afterLoad = true;
                }
            } catch (RuntimeException unavailable) {
                // The menu action anchor is the primary binding; this is only a fallback.
            }
        }
        if (candidates.size() != 1) throw new IllegalStateException("Tab state initialized method is not unique");
        MethodReference ref = candidates.values().iterator().next();
        return unique(index.methods(ref.getDefiningClass()), method -> instance(method)
                && method.getName().equals(ref.getName()) && signature(method, "Z"));
    }

    private Method selectorTabStateGetter() {
        Method marker = selectorTabStateMarker();
        FieldReference stateField = selectorTabStateMarkerField(marker);
        List<Method> getters = new ArrayList<>();
        for (Method method : hierarchyWithInterfaces(marker.getDefiningClass())) {
            if (!instance(method) || !signature(method, "Z")) continue;
            if (fieldReferences(method, "iget-boolean").stream().anyMatch(field -> sameField(field, stateField))) {
                getters.add(method);
            }
        }
        if (getters.size() != 1) throw new IllegalStateException("Tab state getters=" + getters.size());
        return getters.get(0);
    }

    private FieldReference selectorTabStateField() {
        return selectorTabStateMarkerField(selectorTabStateMarker());
    }

    private Method selectorTabStateMarker() {
        Set<String> selectorTypes = selectorTypes();
        Map<String, MethodReference> markers = new LinkedHashMap<>();
        List<Method> anchors = index.anchored("Tabs.TabPersistentStore.StateLoaded");
        if (anchors.isEmpty()) throw new IllegalStateException("StateLoaded anchors=0");
        for (Method observer : anchors) {
            for (MethodReference ref : index.references(observer)) {
                if (!ref.getParameterTypes().isEmpty() || !"V".equals(ref.getReturnType())
                        || !isSelectorOwner(ref.getDefiningClass(), selectorTypes)) continue;
                markers.put(Member.of(ref, false).encode(), ref);
            }
        }
        if (markers.size() != 1) throw new IllegalStateException("StateLoaded markers=" + markers.size());
        MethodReference markerRef = markers.values().iterator().next();
        List<Method> markerMethods = new ArrayList<>();
        for (Method method : hierarchyWithInterfaces(markerRef.getDefiningClass())) {
            if (instance(method) && method.getName().equals(markerRef.getName()) && signature(method, "V")
                    && method.getImplementation() != null) markerMethods.add(method);
        }
        if (markerMethods.size() != 1) {
            throw new IllegalStateException("Tab state marker implementations=" + markerMethods.size());
        }
        return markerMethods.get(0);
    }

    private FieldReference selectorTabStateMarkerField(Method marker) {
        Map<String, FieldReference> reads = booleanFieldRefs(marker, "iget-boolean");
        Map<String, FieldReference> writes = booleanFieldRefs(marker, "iput-boolean");
        reads.keySet().retainAll(writes.keySet());
        if (reads.size() != 1) throw new IllegalStateException("Tab state fields=" + reads.size());
        return reads.values().iterator().next();
    }

    private List<Method> hierarchyWithInterfaces(String type) {
        List<Method> methods = new ArrayList<>();
        collectHierarchy(type, new HashSet<>(), methods);
        return methods;
    }

    private void collectHierarchy(String type, Set<String> seen, List<Method> methods) {
        if (type == null || !seen.add(type) || !index.classes.containsKey(type)) return;
        methods.addAll(index.methods(type));
        var definition = index.definition(type);
        collectHierarchy(definition.getSuperclass(), seen, methods);
        for (String iface : definition.getInterfaces()) collectHierarchy(iface, seen, methods);
    }

    private Set<String> selectorTypes() {
        Set<String> types = new LinkedHashSet<>();
        types.add(index.require("tab_selector").result());
        try { types.add(index.require("startup_selector").result()); } catch (RuntimeException unavailable) { }
        return types;
    }

    private static Map<String, FieldReference> booleanFieldRefs(Method method, String opcode) {
        Map<String, FieldReference> fields = new LinkedHashMap<>();
        for (FieldReference field : fieldReferences(method, opcode)) {
            if ("Z".equals(field.getType())) fields.put(Member.of(field, false).encode(), field);
        }
        return fields;
    }

    private static boolean sameField(FieldReference first, FieldReference second) {
        return first.getDefiningClass().equals(second.getDefiningClass())
                && first.getName().equals(second.getName()) && first.getType().equals(second.getType());
    }

    private boolean isSelectorBoolean(MethodReference method, Collection<String> selectorTypes) {
        return method.getParameterTypes().isEmpty() && "Z".equals(method.getReturnType())
                && isSelectorOwner(method.getDefiningClass(), selectorTypes);
    }

    private boolean isSelectorOwner(String owner, Collection<String> selectorTypes) {
        for (String type : selectorTypes) {
            if (owner.equals(type) || index.implementsType(owner, type) || index.implementsType(type, owner)) return true;
        }
        return false;
    }

    void discoverFrameIdentity() {
        index.resolve("frame_id", () -> {
            Method factory = unique(index.methods(FRAME), method -> !instance(method) && method.getName().equals("create")
                    && signature(method, FRAME, "J", "Lorg/chromium/content/browser/framehost/RenderFrameHostDelegate;", "Z", "I", "I"));
            List<MethodReference> constructors = references(factory).stream()
                    .filter(ref -> ref.getName().equals("<init>") && signature(ref, "V", "I", "I")).collect(java.util.stream.Collectors.toList());
            if (constructors.size() != 1) throw new IllegalStateException("Frame ID constructor is not unique");
            String id = constructors.get(0).getDefiningClass();
            ClassDef definition = index.definition(id);
            long fields = 0;
            for (var field : definition.getInstanceFields()) {
                if (!field.getType().equals("I")) throw new IllegalStateException("Frame ID has an unexpected field");
                fields++;
            }
            if (fields != 2) throw new IllegalStateException("Frame ID must contain two integers");
            unique(index.methods(id), method -> method.getName().equals("equals") && signature(method, "Z", "Ljava/lang/Object;"));
            return unique(index.methods(FRAME), method -> instance(method) && signature(method, id));
        });
        index.resolve("frame_url", () -> unique(index.methods(FRAME), method -> instance(method)
                && signature(method, "Lorg/chromium/url/GURL;")));
    }

    void discoverNavigation() {
        // @CalledByNative contracts retain names and full signatures. Trace parameter stores;
        // neither field names nor declaration order are part of the selection criteria.
        String[] start = {GURL,"I",GURL,"Z","Z","Lorg/chromium/url/Origin;","I","Z","Z","Z","Z","J","Z","Z",STRING,"J",CONTENTS};
        String[] finish = {GURL,"Z","Z","Z","Z","Z","I","I",STRING,"I","Z","Z",STRING,"Lorg/chromium/content_public/browser/Page;","Z","Ljava/util/Map;","I"};
        for (var entry : Map.of("nav_primary",3,"nav_same_document",4,"nav_transition",6,"nav_gesture",8,"nav_contents",16).entrySet())
            index.resolveField(entry.getKey(), () -> parameterStore(index.named(NAV,"didStart","V",start),entry.getValue()));
        index.resolveField("nav_url", () -> parameterStore(index.named(NAV,"didFinish","V",finish),0));
        index.resolveField("nav_renderer", () -> parameterStore(index.named(NAV,"<init>","V","J",GURL,"Z","Z","Z","Z","Z","Z"),2));
        for (var entry : Map.of("nav_error",1,"nav_committed",2,"nav_page",13).entrySet())
            index.resolveField(entry.getKey(), () -> parameterStore(index.named(NAV,"didFinish","V",finish),entry.getValue()));
        index.resolveField("url_spec", () -> uniqueField(index.fields(GURL), field -> !staticField(field) && field.getType().equals(STRING)));
        index.resolveField("url_valid", () -> uniqueField(index.fields(GURL), field -> !staticField(field) && field.getType().equals("Z")));
        index.resolveField("download_tab", () -> uniqueField(index.fields("Lorg/chromium/chrome/browser/tab/TabWebContentsDelegateAndroidImpl;"),
                field -> !staticField(field) && index.implementsType(field.getType(),TAB)));
    }

    void discoverFrameObservers() {
        index.resolveField("observer_list", () -> uniqueField(index.fields(PROXY), field -> !staticField(field) && index.implementsType(field.getType(),"Ljava/lang/Iterable;")));
        index.resolveField("observer_contents", () -> uniqueField(index.fields(index.definition(PROXY).getSuperclass()), field -> !staticField(field) && field.getType().equals(CONTENTS)));
        index.resolve("observer_proxy", () -> index.named(PROXY,"getFromWebContents",PROXY,CONTENTS));
        index.resolve("main_frame", () -> index.referenced(index.anchor("PageContentProviderImpl.queryGetVisibleUrl"), ref -> ref.getDefiningClass().equals(CONTENTS) && signature(ref,RFH)));
        index.resolve("frame_lifecycle", () -> unique(index.methods(FRAME), method -> instance(method) && signature(method,"I")
                && references(method).stream().anyMatch(ref -> signature(ref,"I","I","J"))));
        index.resolve("frame_evaluate", () -> unique(index.methods(FRAME), method -> instance(method)
                && signature(method,"V",STRING,"Lorg/chromium/content_public/browser/JavaScriptCallback;")
                && isolatedWorldCall(method)));
    }

    void discoverScriptInstallation() {
        index.resolve("install_intercept", () -> {
            String base = "Lorg/chromium/components/navigation_interception/InterceptNavigationDelegate;";
            List<Method> candidates = new ArrayList<>();
            for (ClassDef type : index.classes.values()) if (base.equals(type.getSuperclass()) && index.methods(type.getType()).stream().anyMatch(method -> strings(method).contains("Android.TabNavigationInterceptResult."))) candidates.addAll(index.methods(type.getType()));
            return unique(candidates, method -> instance(method) && method.getReturnType().equals("V")
                    && method.getParameterTypes().size()==6 && method.getParameterTypes().subList(0,5).equals(List.of(NAV,GURL,"Z","Z","Z"))
                    && references(method).stream().anyMatch(ref -> ref.getDefiningClass().equals(method.getParameterTypes().get(5).toString())
                        && ref.getName().equals("onResult") && signature(ref,"V","Ljava/lang/Object;")));
        });
        index.resolve("install_result", () -> index.named(index.require("install_intercept").parameters().get(5),"onResult","V","Ljava/lang/Object;"));
    }

    private static boolean plusClick(Method m) {
        return instance(m) && m.getName().equals("onClick") && signature(m, "V", "Landroid/view/View;");
    }

    private void discoverPlusButtons() {
        // The address-bar shortcut has a different click listener from the tab switcher.
        index.resolve("plus_address_bar", () -> {
            String creator = index.require("tab_creator").result();
            return unique(index.anchored("MobileTopToolbarOptionalButtonNewTab"), m -> plusClick(m)
                    && references(m).stream().anyMatch(r -> signature(r, creator, "Z"))
                    && references(m).stream().anyMatch(r -> creator.equals(r.getDefiningClass())
                            && signature(r, "V", "I")));
        });
        index.resolve("plus_toolbar", () -> unique(index.anchored("MobileTopToolbarNewTabButton"), m -> plusClick(m)
                && strings(m).contains("MobileToolbarStackViewNewIncognitoTab")
                && references(m).stream().anyMatch(r -> TABBED.equals(r.getDefiningClass())
                        && signature(r, index.require("tab_creator").result(), "Z"))));
        index.resolve("plus_ntp_url", () -> {
            Method launch = index.anchor("TabCreator.launchNtp");
            if (!strings(launch).contains("chrome-native://newtab/")) throw new IllegalStateException("Missing NTP URL");
            List<MethodReference> urls = references(launch).stream().filter(r -> signature(r, STRING, STRING))
                    .collect(java.util.stream.Collectors.toList());
            if (urls.size() != 1) throw new IllegalStateException("Ambiguous NTP resolver");
            MethodReference url = urls.get(0);
            return unique(index.methods(url.getDefiningClass()), m -> m.equals(url) && instance(m)
                    && m.getImplementation() != null && strings(m).contains("chrome://newtab/"));
        });
        for (boolean dialog : new boolean[]{true, false}) {
            index.resolve(dialog ? "plus_group_dialog" : "plus_group_strip", () -> unique(index.anchored("MobileNewTabOpened."),
                    m -> plusClick(m) && strings(m).contains("chrome-native://newtab/")
                    && references(m).stream().anyMatch(r -> r.getDefiningClass().equals(index.require("plus_ntp_url").owner())
                            && signature(r, STRING, STRING))
                    && (dialog ? strings(m).contains("TabGridDialog.Exit") : references(m).stream().anyMatch(r ->
                            TAB.equals(r.getDefiningClass()) && r.getName().equals("isIncognito") && signature(r, "Z")))));
        }
    }

    private Method resumeCreatedContents() {
        String creator = index.require("tab_creator").result();
        List<Method> candidates = new ArrayList<>();
        for (ClassDef type : index.classes.values()) {
            if (!type.getInterfaces().contains(creator) && !creator.equals(type.getSuperclass())
                    && !creator.equals(type.getType())) continue;
            for (Method method : type.getMethods()) {
                if (!instance(method) || !signature(method, TAB, "Lorg/chromium/content_public/browser/LoadUrlParams;",
                        STRING, "I", TAB, "I", "Landroid/content/Intent;", "Z")) continue;
                Set<String> markers = strings(method);
                if (!markers.contains("ChromeTabCreator.createNewTab") || !markers.contains("com.android.chrome.parent_intent")) continue;
                for (MethodReference ref : references(method)) {
                    if (ref.getDefiningClass().equals(CONTENTS) && signature(ref, "V")) {
                        candidates.add(unique(index.methods(CONTENTS), m -> instance(m) && m.getName().equals(ref.getName()) && signature(m, "V")));
                    }
                }
            }
        }
        return unique(candidates, method -> true);
    }

    private boolean isolatedWorldCall(Method method) {
        int[] found={0};
        ChromeDexFlow.visit(method,(instruction,origins,regs) -> {
            if (!(instruction instanceof ReferenceInstruction ref) || !(ref.getReference() instanceof MethodReference call)) return;
            // Multiplexed JNI: dispatcher selector is intentionally unconstrained. Validate
            // world ID, script and callback argument positions, and that the callee is native.
            if (signature(call,"V","I","I","J","Ljava/lang/Object;","Ljava/lang/Object;") && regs.length==6
                    && Long.valueOf(4).equals(origins.get(regs[1])) && Integer.valueOf(0).equals(origins.get(regs[4])) && Integer.valueOf(1).equals(origins.get(regs[5]))) {
                Method nativeMethod=index.named(call.getDefiningClass(),call.getName(),call.getReturnType(),call.getParameterTypes().stream().map(CharSequence::toString).toArray(String[]::new));
                if ((nativeMethod.getAccessFlags() & 0x100)!=0) found[0]++;
            }
        });
        return found[0]==1;
    }
}
