package dev.turnfab;

import java.util.*;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class McpServerConfig extends ConfigBase {

	public Map<String, Server> servers = new LinkedHashMap<>();

	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Server {
		public String url = "";
		/**
		 * The executable of a stdio MCP server. When it is set, the server is started as a local
		 * subprocess and this field wins over {@link #url}; keep it to the program alone and put
		 * everything after it in {@link #args}, one entry per argument.
		 */
		public String command = "";
		/** Arguments of {@link #command}, in the order they are passed to the subprocess. */
		public List<String> args = new ArrayList<>();
		public Map<String, String> headers = new LinkedHashMap<>();
		public String protocolVersion = DynamicMcpToolProvider.DEFAULT_PROTOCOL_VERSION;
		public List<String> excludeTools = new ArrayList<>();
		public List<String> excludeWriteTools = new ArrayList<>();
		public List<String> includeTools = new ArrayList<>();
		public boolean debugTransport = false;
	}
}
