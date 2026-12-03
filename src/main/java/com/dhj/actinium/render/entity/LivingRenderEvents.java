package com.dhj.actinium.render.entity;

import com.dhj.actinium.mixinterface.features.events.EventBusAccess;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.EntityLivingBase;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.ListenerList;

import java.util.Objects;

/** Avoids allocating living-render events when their current bus has no listeners. */
public final class LivingRenderEvents {
    private static ListenerList preListeners;
    private static ListenerList postListeners;
    private static ListenerList specialsPreListeners;
    private static ListenerList specialsPostListeners;
    private static Runnable beforeDispatch = () -> {};

    private LivingRenderEvents() {}

    /** Installs the renderer's state boundary without making event dispatch initialize graphics resources. */
    public static void setBeforeDispatch(Runnable callback) {
        beforeDispatch = Objects.requireNonNull(callback, "callback");
    }

    /** Preserves the deprecated constructor's partial-tick value. */
    public static <T extends EntityLivingBase> boolean pre(EventBus bus, EntityLivingBase entity,
            RenderLivingBase<T> renderer, double x, double y, double z) {
        return pre(bus, entity, renderer, 1.0f, x, y, z);
    }

    /** Posts a fresh cancellable event whenever this bus currently has a matching listener. */
    public static <T extends EntityLivingBase> boolean pre(EventBus bus, EntityLivingBase entity,
            RenderLivingBase<T> renderer, float partialTicks, double x, double y, double z) {
        final EventBusAccess access = (EventBusAccess) bus;
        if (access.actinium$isShutdown()) return false;
        final boolean known = preListeners != null;
        if (known && preListeners.getListeners(access.actinium$getBusId()).length == 0) return false;
        final RenderLivingEvent.Pre<T> event = new RenderLivingEvent.Pre<>(entity, renderer, partialTicks, x, y, z);
        if (preListeners == null) preListeners = event.getListenerList();
        if (known || preListeners.getListeners(access.actinium$getBusId()).length != 0) beforeDispatch.run();
        return bus.post(event);
    }

    /** Preserves the deprecated constructor's partial-tick value. */
    public static <T extends EntityLivingBase> boolean post(EventBus bus, EntityLivingBase entity,
            RenderLivingBase<T> renderer, double x, double y, double z) {
        return post(bus, entity, renderer, 1.0f, x, y, z);
    }

    /** Preserves normal post-event dispatch and exception handling for subscribed listeners. */
    public static <T extends EntityLivingBase> boolean post(EventBus bus, EntityLivingBase entity,
            RenderLivingBase<T> renderer, float partialTicks, double x, double y, double z) {
        final EventBusAccess access = (EventBusAccess) bus;
        if (access.actinium$isShutdown()) return false;
        final boolean known = postListeners != null;
        if (known && postListeners.getListeners(access.actinium$getBusId()).length == 0) return false;
        final RenderLivingEvent.Post<T> event = new RenderLivingEvent.Post<>(entity, renderer, partialTicks, x, y, z);
        if (postListeners == null) postListeners = event.getListenerList();
        if (known || postListeners.getListeners(access.actinium$getBusId()).length != 0) beforeDispatch.run();
        return bus.post(event);
    }

    /** Retains name-event cancellation even when the entity would not draw a nameplate. */
    public static <T extends EntityLivingBase> boolean specialsPre(EventBus bus, EntityLivingBase entity,
            RenderLivingBase<T> renderer, double x, double y, double z) {
        final EventBusAccess access = (EventBusAccess) bus;
        if (access.actinium$isShutdown()) return false;
        final boolean known = specialsPreListeners != null;
        if (known && specialsPreListeners.getListeners(access.actinium$getBusId()).length == 0) return false;
        final RenderLivingEvent.Specials.Pre<T> event = new RenderLivingEvent.Specials.Pre<>(entity, renderer, x, y, z);
        if (specialsPreListeners == null) specialsPreListeners = event.getListenerList();
        if (known || specialsPreListeners.getListeners(access.actinium$getBusId()).length != 0) beforeDispatch.run();
        return bus.post(event);
    }

    /** Posts the original name-event completion callback only when a listener can receive it. */
    public static <T extends EntityLivingBase> boolean specialsPost(EventBus bus, EntityLivingBase entity,
            RenderLivingBase<T> renderer, double x, double y, double z) {
        final EventBusAccess access = (EventBusAccess) bus;
        if (access.actinium$isShutdown()) return false;
        final boolean known = specialsPostListeners != null;
        if (known && specialsPostListeners.getListeners(access.actinium$getBusId()).length == 0) return false;
        final RenderLivingEvent.Specials.Post<T> event = new RenderLivingEvent.Specials.Post<>(entity, renderer, x, y, z);
        if (specialsPostListeners == null) specialsPostListeners = event.getListenerList();
        if (known || specialsPostListeners.getListeners(access.actinium$getBusId()).length != 0) beforeDispatch.run();
        return bus.post(event);
    }
}
