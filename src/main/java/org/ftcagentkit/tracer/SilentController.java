package org.ftcagentkit.tracer;

import java.lang.reflect.Proxy;

/**
 * The motor and servo constructors send a motor or servo type to their controller, and on a REV
 * hub that sends motor parameters. A traced device is built against a controller of this kind,
 * which ignores every call, and only then pointed at the real controller. Building the copy
 * therefore sends nothing to the hub.
 */
final class SilentController {
    private SilentController() {
    }

    static <T> T of(Class<T> controllerInterface) {
        return controllerInterface.cast(Proxy.newProxyInstance(
                SilentController.class.getClassLoader(),
                new Class<?>[] {controllerInterface},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("toString")) return "SilentController";
                    if (name.equals("hashCode")) return System.identityHashCode(proxy);
                    if (name.equals("equals")) return proxy == args[0];
                    Class<?> r = method.getReturnType();
                    if (r == boolean.class) return false;
                    if (r == int.class) return 0;
                    if (r == long.class) return 0L;
                    if (r == double.class) return 0.0;
                    if (r == float.class) return 0f;
                    return null;
                }));
    }
}
