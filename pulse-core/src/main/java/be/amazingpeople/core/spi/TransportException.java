package be.amazingpeople.core.spi;

/** The broker refused or could not confirm an operation. Checked: callers must decide. */
public class TransportException extends Exception {
  private static final long serialVersionUID = 1L;

  public TransportException(String message) {
    super(message);
  }

  public TransportException(String message, Throwable cause) {
    super(message, cause);
  }
}
