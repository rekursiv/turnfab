package dev.turnfab;

import com.cathive.fx.guice.FXMLController;
import com.cathive.fx.guice.GuiceFXMLLoader;
import com.google.common.eventbus.EventBus;
import com.google.inject.Inject;
import javafx.application.Platform;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.fxml.FXML;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.logging.Logger;
import java.util.regex.Pattern;

@FXMLController
public class SessionController {

	@Inject private Logger log;
	@Inject private SystemConfig sysCfg;
	@Inject private EventBus eb;
	@Inject private GuiceFXMLLoader fxmlLoader;
	@Inject private ConfigManager<SystemConfig> sysCfgMgr;

	@FXML private TableView<SessionData> tbvSessions;
	@FXML private TableColumn<SessionData, String> tbcSessionName;
	@FXML private TableColumn<SessionData, Integer> tbcTurns;
	@FXML private TableColumn<SessionData, Integer> tbcTokens;
	@FXML private TableColumn<SessionData, String> tbcMcpServers;
	@FXML private TableColumn<SessionData, String> tbcToolContext;
	@FXML private TableColumn<SessionData, String> tbcUserPrompt;

	@FXML private TextArea txaSystemPrompt;
	@FXML private TextArea txaUserPrompt;

	@FXML private TextField txfMcpServers;
	@FXML private TextField txfToolContext;

	@FXML private Label lblSessionPath;
	@FXML private ToggleGroup tlgDir;

	private final ConfigManager<SetupConfig> setupCfgMgr = ConfigManager.yaml(SetupConfig.class, null);
	private SessionData selectedSession;
	private String sessionPath;

	@FXML
	private void initialize() {
		tbvSessions.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_LAST_COLUMN);

		tbcSessionName.setCellValueFactory(f -> new SimpleStringProperty(f.getValue().getName()));
		tbcTurns.setCellValueFactory(f -> new SimpleIntegerProperty(f.getValue().getTurns()).asObject());
		tbcTokens.setCellValueFactory(f -> new SimpleIntegerProperty(f.getValue().getTokens()).asObject());
		tbcMcpServers.setCellValueFactory(f -> new SimpleStringProperty(list2csv(f.getValue().getSetupConfig().mcpServers)));
		tbcToolContext.setCellValueFactory(f -> new SimpleStringProperty(list2csv(f.getValue().getSetupConfig().toolContext)));
		tbcUserPrompt.setCellValueFactory(f -> new SimpleStringProperty(f.getValue().getUserPrompt()));

		tbvSessions.getSelectionModel().selectedItemProperty().addListener(
				(_, _, newValue) -> onSelect(newValue));

		sessionPath = sysCfg.sessionPath;
		setWorkingDir(sysCfg.sessionSubDir);
		setSubDir(sysCfg.sessionSubDir);
	}

    @FXML
	public void onSetWorkingDir() {
		setWorkingDir(getSubDir());
	}

    @FXML
	public void onMoveSelected() {
		if (selectedSession == null) return;
		String destDir = null;
		String subDir = getSubDir();
		if (subDir.isBlank()) destDir = sessionPath;
		else destDir = sessionPath + subDir + "/";
		if (destDir.equals(sysCfg.sessionPath)) {
			log.warning("Move Selected: cannot move session, src and dest are the same");
		} else {
			String srcPathStr = System.getProperty("user.dir")+"/"+sysCfg.sessionPath+selectedSession.getName();
			String dstPathStr = System.getProperty("user.dir")+"/"+destDir+selectedSession.getName();
//			log.info("Move Selected: moving session from " + srcPathStr + " to " + dstPathStr);
            try {
                Files.move(Paths.get(srcPathStr), Paths.get(dstPathStr));
            } catch (IOException e) {
				log.warning("Move Selected: error moving session: " + e.getMessage());
            }
			tbvSessions.getItems().remove(selectedSession);
        }
	}

	@FXML
	public void onHistory() {
		if (selectedSession != null) {
//			eb.post(new SessionLoadEvent(selectedSession.getName(), sysCfg.sessionPath, 0));
			viewHistory(null);
		}
	}

	@FXML
	public void onSetup() {
		if (selectedSession != null) {
			eb.post(new SessionSetupEvent(selectedSession.getName(), selectedSession.getSetupConfig(), false));
		}
	}

	@FXML
	public void onContinue() {
		if (selectedSession != null) {
			eb.post(new SessionSetupEvent(selectedSession.getName(), selectedSession.getSetupConfig(), true));
			eb.post(new SessionLoadEvent(selectedSession.getName(), sysCfg.sessionPath, selectedSession.getTurns()));
		}
	}

	@FXML
	public void onBrowseFiles() {
		String path = sysCfg.sessionPath;
		if (selectedSession!=null) path+=selectedSession.getName();
        try {
            Desktop.getDesktop().open(Path.of(path).toFile());
        } catch (IOException e) {
            log.warning("Error browsing files: "+e.getMessage());
        }
	}

	@FXML
	public void onViewMdFile() {
		File file = askUserWhatToLoad();
		if (file != null) {
			viewHistory(file);
		}
	}

	@FXML
	public void onSaveDefaultSubDir() {
		String temp = sysCfg.sessionPath;
		sysCfg.sessionPath = sessionPath;
		sysCfg.sessionSubDir = getSubDir();
        try {
            sysCfgMgr.save(sysCfg);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        sysCfg.sessionPath = temp;
	}

	private String getSubDir() {
		Toggle selected = tlgDir.getSelectedToggle();
		if (selected == null) return "";
		else return (String) selected.getUserData();
	}

	private void setSubDir(String sessionSubDir) {
		for (Toggle toggle : tlgDir.getToggles()) {
			if (toggle.getUserData().equals(sessionSubDir)) {
				toggle.setSelected(true);
				break;
			}
		}
	}

	private void setWorkingDir(String subDir) {
		if (subDir.isBlank()) sysCfg.sessionPath = sessionPath;
		else sysCfg.sessionPath = sessionPath + subDir + "/";
		lblSessionPath.setText(sysCfg.sessionPath);
		tbvSessions.getItems().clear();
		walkSessions();
	}

	private void viewHistory(File file) {
        GuiceFXMLLoader.Result res = null;
        try {
            res = fxmlLoader.load(getClass().getResource("History.fxml"));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        HistoryController ctlr = (HistoryController) res.getController();
		Scene scene = new Scene(res.getRoot());
		scene.getStylesheets().add(getClass().getResource("application.css").toExternalForm());
		Stage stage = new Stage();
		if (file == null) stage.setTitle("Session History: "+selectedSession.getName());
		else stage.setTitle("MD File: "+file.getName());
		stage.setScene(scene);
		stage.show();

		if (file == null) {
			Platform.runLater(() -> ctlr.loadHistoryFromSession(selectedSession.getName(), sysCfg.sessionPath));
		} else {
			Platform.runLater(() -> ctlr.loadHistoryFromFile(file));
		}
	}

	private void onSelect(SessionData sessionData) {
		selectedSession = sessionData;
		if (sessionData==null) {
			txaSystemPrompt.setText("");
			txaUserPrompt.setText("");
			txfMcpServers.setText("");
			txfToolContext.setText("");
		} else {
			txaSystemPrompt.setText(sessionData.getSetupConfig().systemPrompt);
			txaUserPrompt.setText(sessionData.getSetupConfig().userPrompt);
			txfMcpServers.setText(list2csv(sessionData.getSetupConfig().mcpServers));
			txfToolContext.setText(list2csv(sessionData.getSetupConfig().toolContext));
		}

	}

	private String list2csv(List<String> list) {
		return String.join(", ", list.stream().map(String::trim).toArray(String[]::new));
	}

	private void walkSessions() {
        File[] files = Path.of(sysCfg.sessionPath).toFile().listFiles();
        assert files != null;
        for (var sessionDir : files) {
			if (sessionDir.isDirectory() && !sessionDir.getName().startsWith("_")) {
				var sessionName = sessionDir.getName();
                SetupConfig setupConfig = null;
                try {
                    setupConfig = setupCfgMgr.loadFromFile(sysCfg.sessionPath+sessionName+"/setup.yaml");
                } catch (Exception e) {
                    log.warning("Error loading session config: "+e.getMessage());
                }
				if (setupConfig != null) tbvSessions.getItems().add(new SessionData(setupConfig, sessionName));
			}
		}
	}

	private File askUserWhatToLoad() {
		FileChooser fileChooser = new FileChooser();
		fileChooser.setInitialDirectory(new File("../turnfab_sessions_legacy"));
		fileChooser.setTitle("Load Markdown File:");
		fileChooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("Markdown Files", "*.md"));
		return fileChooser.showOpenDialog(tbvSessions.getScene().getWindow());
	}

	private record SessionData(SetupConfig setupConfig, String sessionName) {
		public String getName() {
			return sessionName;
		}
		public int getTurns() {
			return setupConfig.numTurns;
		}
		public int getTokens() {
			return setupConfig.numTokens;
		}
		public String getUserPrompt() {
			return FLATTEN.matcher(setupConfig.userPrompt==null?"":setupConfig.userPrompt).replaceAll(" ").trim();
		}
		public SetupConfig getSetupConfig() {
			return setupConfig;
		}
		private static final Pattern FLATTEN = Pattern.compile("\\s*\\R\\s*");
	}
}
