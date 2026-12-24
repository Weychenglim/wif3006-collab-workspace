package team15.hub;

import java.util.function.Function;

public interface DispatcherResolver {
    <T> T use(Function<NotificationDispatcher, T> action);
}
