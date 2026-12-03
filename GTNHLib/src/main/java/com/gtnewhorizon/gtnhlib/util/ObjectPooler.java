package com.gtnewhorizon.gtnhlib.util;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;

import java.util.Collection;
import java.util.function.Supplier;

public final class ObjectPooler<T> {
    private final Supplier<T> instanceSupplier;
    private final ObjectList<T> availableInstances = new ObjectArrayList<>();

    public ObjectPooler(Supplier<T> instanceSupplier) {
        this.instanceSupplier = instanceSupplier;
    }

    public T getInstance() {
        T instance = availableInstances.isEmpty() ? null : availableInstances.remove(availableInstances.size() - 1);
        return instance != null ? instance : instanceSupplier.get();
    }

    public void releaseInstance(T instance) {
        if (instance != null) {
            availableInstances.add(instance);
        }
    }

    public void releaseInstances(Collection<T> instances) {
        for (T instance : instances) {
            releaseInstance(instance);
        }
        instances.clear();
    }
}
