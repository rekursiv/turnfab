package dev.turnfab;

import com.cathive.fx.guice.FXMLController;
import com.google.inject.Inject;
import javafx.fxml.FXML;
import javafx.scene.layout.StackPane;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.logging.Logger;

@FXMLController
public class HistoryController {

	@Inject private Logger log;
	@Inject private MarkstreamView msView;

	@FXML private StackPane stpMsView;

	@FXML
	private void initialize() {
		stpMsView.getChildren().add(msView.getView());
	}

	public void loadHistoryFromSession(String name, String path) {
		File mdFile = new File(path+"/"+name, "history.md");
        msView.reset();
        try {
            msView.loadSession(Files.readString(mdFile.toPath()), Integer.MAX_VALUE);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

	public void loadHistoryFromFile(File file) {
		msView.reset();
        try {
			int mdStart = -1;
			List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
			if (lines.getFirst().equals("---")) {
				for (int i = 1; i < lines.size(); i++) {
					if (lines.get(i).equals("---")) { mdStart = i; break; }
				}
				log.info("SESSION FILE md starts at: "+mdStart);
			}
			String markdown = String.join("\n", lines.subList(mdStart + 1, lines.size()));
            msView.loadSession(markdown, Integer.MAX_VALUE);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

}
