package dev.turnfab;

import com.cathive.fx.guice.FXMLController;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.inject.Inject;
import dev.langchain4j.internal.JsonSchemaElementJsonUtils;
import dev.langchain4j.service.tool.AiServiceTool;
import dev.langchain4j.service.tool.ToolProviderResult;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;

import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Pattern;

@FXMLController
public class ToolViewController {

	@Inject private Logger log;
	@Inject private DynamicMcpToolProvider toolProvider;

	@FXML private TableView<ToolWrapper> tbvTools;
	@FXML private TableColumn<ToolWrapper, String> tbcToolName;
	@FXML private TableColumn<ToolWrapper, Integer> tbcToolNumParams;
	@FXML private TableColumn<ToolWrapper, String> tbcToolDesc;

	@FXML private TextArea txaDesc;
	@FXML private TextArea txaParams;

	@FXML
	private void initialize() {
		tbvTools.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_LAST_COLUMN);
		// Columns are declared in FXML; the values come from ToolWrapper accessors here.
		tbcToolName.setCellValueFactory(f -> new SimpleStringProperty(f.getValue().getName()));
		tbcToolNumParams.setCellValueFactory(f -> new SimpleIntegerProperty(f.getValue().getNumParameters()).asObject());
		tbcToolDesc.setCellValueFactory(f -> new SimpleStringProperty(f.getValue().getDescForTable()));

		ToolProviderResult tpr = toolProvider.provideTools(null);
		tbvTools.setItems(FXCollections.observableArrayList(
				tpr.aiServiceTools().stream().map(ToolWrapper::new).toList()));
		tbvTools.getSelectionModel().selectedItemProperty().addListener(
				(_, _, newValue) -> onSelect(newValue));

		tbvTools.addEventHandler(MouseEvent.MOUSE_PRESSED, this::copyNameOnRightClick);
	}

	/**
	 * A plain right-click puts the tool's name on the system clipboard, no menu in the way.
	 * Handled on press rather than on ContextMenuEvent, because that event carries the table
	 * as its target and not the cell, so the row would be unfindable.
	 * The row under the pointer wins even if it wasn't the selected one, so copying from a
	 * stale selection is impossible.
	 */
	private void copyNameOnRightClick(MouseEvent e) {
		if (e.getButton() != MouseButton.SECONDARY) return;
		int index = indexUnderMouse(e);
		if (index < 0) return;
		ToolWrapper tool = tbvTools.getItems().get(index);
		tbvTools.getSelectionModel().clearAndSelect(index);  // tell the user what just got copied
		String name = tool.getName();
		if (name == null || name.isEmpty()) return;
		ClipboardContent content = new ClipboardContent();
		content.putString(name);
		if (!Clipboard.getSystemClipboard().setContent(content))
			log.warning("Clipboard rejected the copy of " + name);
		e.consume();
	}

	/**
	 * Index of the row the pointer is over, or -1 for blank table area. Header cells are
	 * IndexedCells too, so only a real TableRow counts.
	 */
	private int indexUnderMouse(MouseEvent e) {
		if (!(e.getTarget() instanceof Node target)) return -1;
		for (Node n = target; n != null && n != tbvTools; n = n.getParent()) {
			if (n instanceof TableRow<?> row) return row.getIndex();
		}
		return -1;
	}

    private void onSelect(ToolWrapper tool) {
		if (tool == null) {
			txaDesc.clear();
			txaParams.clear();
			return;
		}
		txaDesc.setText(tool.getDescription());
		txaParams.setText(tool.getParameters());
    }


	private record ToolWrapper(AiServiceTool tool) {
		public String getName() {
			return tool.name();
		}
		public String getDescription() {
			return tool.toolSpecification().description();
		}
		public String getParameters() {
			try {
				Map<String, Object> map = JsonSchemaElementJsonUtils.toMap(
						tool.toolSpecification().parameters());
				return new ObjectMapper().writerWithDefaultPrettyPrinter()
						.writeValueAsString(map);
			} catch (JsonProcessingException e) {
				return String.valueOf(tool.toolSpecification().parameters());
			}
		}
		public int getNumParameters() {
			return tool.toolSpecification().parameters().properties().size();
		}
		/**
		 * Full description, collapsed to one line. No length cap: the cell truncates
		 * itself with an ellipsis, so widening the column shows more text.
		 */
		public String getDescForTable() {
			return FLATTEN.matcher(getDescription()==null?"":getDescription()).replaceAll(" ").trim();
		}
		@Override public String toString() {
			return getName()+": ("+getNumParameters()+")   "+getDescForTable();
		}

		private static final Pattern FLATTEN = Pattern.compile("\\s*\\R\\s*");
	}
}
