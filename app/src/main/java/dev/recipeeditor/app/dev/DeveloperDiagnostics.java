package dev.recipeeditor.app.dev;

import ch.qos.logback.classic.*;
import java.util.Optional;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.LoggerFactory;

public final class DeveloperDiagnostics implements AutoCloseable {
    private final Logger logger;
    private final Level previous;
    private final DeveloperLogBuffer buffer;
    private final DeveloperConsoleAppender appender;
    private DeveloperConsoleWindow window;

    public static Optional<DeveloperDiagnostics> activate(final ApplicationMode mode) {
        return mode==ApplicationMode.DEV?Optional.of(new DeveloperDiagnostics()):Optional.empty();
    }
    private DeveloperDiagnostics() {
        buffer=new DeveloperLogBuffer(Integer.parseInt(System.getProperty("app.devLogCapacity","10000")));
        final var context=(LoggerContext)LoggerFactory.getILoggerFactory();
        logger=context.getLogger("dev.recipeeditor");
        previous=logger.getLevel();
        appender=new DeveloperConsoleAppender(buffer);
        appender.setContext(context);appender.setName("DEVELOPER_CONSOLE");appender.start();
        logger.addAppender(appender);logger.setLevel(Level.DEBUG);
    }
    public void attach(final Stage primary) {
        if(window!=null){window.show();return;}
        window=new DeveloperConsoleWindow(primary,buffer,enabled->logger.setLevel(enabled?Level.TRACE:Level.DEBUG));
        final var open=new Button("Developer Console");
        open.setOnAction(e->window.show());
        final var shell=(javafx.scene.layout.BorderPane)primary.getScene().getRoot();
        final var bars=(VBox)shell.getTop();
        ((ToolBar)bars.getChildren().getLast()).getItems().add(open);
        window.show();
    }
    @Override public void close() {
        if(window!=null){window.close();window=null;}
        logger.detachAppender(appender);appender.stop();logger.setLevel(previous);
    }
}
