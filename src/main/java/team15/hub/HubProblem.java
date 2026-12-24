package team15.hub;

public final class HubProblem extends RuntimeException {
    private final int status;

    public HubProblem(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
