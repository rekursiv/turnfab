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
		/**
		 * Environment variables of the stdio subprocess, for a server that wants its configuration
		 * or its credentials passed that way. Ignored by a server that is addressed by url.
		 */
		public Map<String, String> environment = new LinkedHashMap<>();
		/**
		 * The directory the stdio subprocess starts in. When it is unset, the subprocess inherits
		 * the directory of this application; use it for servers that resolve files relative to
		 * their working directory. Ignored by a server that is addressed by url.
		 */
		public String workingDirectory = "";
		public Map<String, String> headers = new LinkedHashMap<>();
		public String protocolVersion = DynamicMcpToolProvider.DEFAULT_PROTOCOL_VERSION;
		public List<String> excludeTools = new ArrayList<>();
		public List<String> excludeWriteTools = new ArrayList<>();
		public List<String> includeTools = new ArrayList<>();
		public boolean debugTransport = false;
	}
}
