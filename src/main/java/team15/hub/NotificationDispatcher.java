package team15.hub;

/** An in-app delivery plug-in. Composing a delivery must be safe to retry. */
public interface NotificationDispatcher {
    record Delivery(String channel, String message) {}

    String name();

    Delivery dispatchPoll(String question);

    static NotificationDispatcher inApp(String name, String prefix) {
        return new NotificationDispatcher() {
            public String name() {
                return name;
            }

            public Delivery dispatchPoll(String question) {
                return new Delivery(name, prefix + question);
            }
        };
    }
}
