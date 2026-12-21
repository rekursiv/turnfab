package dev.turnfab;

import com.google.common.eventbus.EventBus;
import com.google.inject.Inject;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.service.tool.AiServiceTool;
import dev.langchain4j.service.tool.ToolProviderResult;

import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;


public class ToolManager {

    @Inject private Logger log;
    @Inject private EventBus eb;
    @Inject private SetupConfig setupCfg;
    @Inject private DynamicMcpToolProvider toolProvider;
    @Inject private ToolContextManager ctxMgr;

    private final ConfigManager<McpServerConfig> mcpServerCfgMgr =
            ConfigManager.yaml(McpServerConfig.class, "../turnfab_config/mcp_servers.yaml");
    private final ConfigManager<McpJetBrainsConfig> jbProjectCfgMgr =
            ConfigManager.yaml(McpJetBrainsConfig.class, "../turnfab_config/jet_brains.yaml");
    private final ConfigManager<ToolContextConfig> toolCfgMgr =
            ConfigManager.yaml(ToolContextConfig.class, "../turnfab_config/tool_context.yaml");

    /** The exact tool definitions currently registered, cached so token estimates do not have to list tools. */
    private List<ToolSpecification> cachedToolSpecs = List.of();

    private McpServerConfig mcpServerCfg;
    private McpServerConfig.Server jbMcpMetaDef;
    private ToolContextConfig toolCfg;
    /**
     * The server names the last {@link #loadTools()} successfully applied. Loading a session is a replace,
     * not an add: what the session did not ask for has to be closed, not just left running.
     */
    private List<String> enabledNames;

    public void init() {
        mcpServerCfg = mcpServerCfgMgr.load();

        // store Jet Brains meta-definition for merging in loadTools()
        // and take out of main list of fully defined MCP servers
        jbMcpMetaDef = mcpServerCfg.servers.remove("jetbrains");

       toolCfg = toolCfgMgr.load();
       refreshToolSpecifications();
    }

    public List<String> getMcpServerList() {
        return mcpServerCfg.servers.keySet().stream().toList();
    }

    public List<String> getToolContextList() {
        return toolCfg.context.keySet().stream().toList();
    }

    public String getToolContextPreview(String name) {
        if (toolCfg==null) return "toolCfg is null.";
        List<ToolContextConfig.Context> context = toolCfg.context.get(name);
        if (context == null) return "name not found";
        return ctxMgr.getPreview(context);
    }

    public void loadTools() throws Exception {
        if (mcpServerCfg==null || jbMcpMetaDef==null || toolCfg==null) {
            enabledNames = null;
            log.warning("Tool configs are not loaded, so the tool setup stays as it is.");
            return;
        }

        List<String> enabled = new ArrayList<>(setupCfg.mcpServers);

        if (setupCfg.toolContext!=null) {
            for (String tc : setupCfg.toolContext) {
                List<ToolContextConfig.Context> ctx = toolCfg.context.get(tc);
                if (ctx == null) {
                    log.warning("No tool context found for " + tc);
                } else {
                    for (ToolContextConfig.Context c : ctx) {
                        if (c.mcpName != null) enabled.add(c.mcpName);
                    }
                }
            }
        }

        McpJetBrainsConfig jbProjects = jbProjectCfgMgr.load();
        Map<String, McpServerConfig.Server> mergedCfg = new LinkedHashMap<>(mcpServerCfg.servers);

        // Expand the "jetbrains" template into one server per configured project.
        if (jbMcpMetaDef != null) {
            for (McpJetBrainsConfig.Project project : jbProjects.projects) {
//                log.info("Expanding jetbrains template for project: " + project.name);
                McpServerConfig.Server ns = new McpServerConfig.Server();
                ns.url = "http://127.0.0.1:"+project.port+"/stream";
                ns.headers.put("IJ_MCP_SERVER_PROJECT_PATH", project.projectPath);
                ns.protocolVersion = jbMcpMetaDef.protocolVersion;
                ns.excludeTools.addAll(jbMcpMetaDef.excludeTools);
                ns.includeTools.addAll(jbMcpMetaDef.includeTools);
                if (project.readOnly) ns.excludeTools.addAll(jbMcpMetaDef.excludeWriteTools);
                ns.debugTransport = jbMcpMetaDef.debugTransport;
                mergedCfg.put(project.name, ns);
            }
        }

        // For each enabled name, look it up and register it.
        for (String name : enabled) {
            McpServerConfig.Server s = mergedCfg.get(name);
            if (s != null) {
                addServer(name, s);
            } else {
                log.warning("No MCP server definition found for enabled server '" + name + "'.");
            }
        }

        enabledNames = List.copyOf(enabled);
        closeServersNotEnabled(enabledNames);

        ctxMgr.resetPrompt();
        if (setupCfg.toolContext!=null) {
            for (String tc : setupCfg.toolContext) {
                ctxMgr.buildPrompt(toolCfg.context.get(tc));
            }
        }

        toolProvider.setToolSpecificationMapper(new TurnfabToolSpecMapper());
        refreshToolSpecifications();
    }


    /**
     * Turns one config-file server into a live connection. Which kind of address the config meant
     * is decided here by the one field that says so, and each kind goes through its own factory, so
     * the options that belong to a transport are the only ones that can reach it.
     */
    public void addServer(String name, McpServerConfig.Server server) throws Exception {
        boolean stdio = server.command != null && !server.command.isBlank();
        var transport = stdio
                ? DynamicMcpToolProvider.ServerConfig.Transport.stdio(server.command, server.args,
                        toMap(server.environment, "environment", name), server.workingDirectory,
                        server.debugTransport)
                : DynamicMcpToolProvider.ServerConfig.Transport.http(server.url,
                        toMap(server.headers, "headers", name), server.debugTransport);

        toolProvider.addServer(new DynamicMcpToolProvider.ServerConfig(name, transport,
                server.protocolVersion, toSet(server.excludeTools), toSet(server.includeTools)));
    }

    public String getPrompt() {
        return ctxMgr.getPrompt();
    }

    public String getPromptSummary() {
        return ctxMgr.getPromptSummary();
    }




    /** Hand-edited YAML can carry an explicit null where a tool list was expected. */
    private static Set<String> toSet(java.util.List<String> list) {
        return (list == null) ? Set.of() : Set.copyOf(list);
    }

    /** The same trap for a map: a key written without a value carries an explicit null. */
    private static Map<String, String> toMap(Map<String, String> map, String field, String name) {
        if (map == null) return Map.of();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (entry.getValue() == null) {
                throw new IllegalArgumentException("MCP server '" + name + "' has a key '" + entry.getKey()
                        + "' without a value in " + field);
            }
        }
        return Map.copyOf(map);
    }

    /**
     * Closes live MCP clients that the current selection does not ask for. The provider's key list is
     * iterated from a snapshot, so closing each stale client does not disturb the iteration.
     */
    private void closeServersNotEnabled(List<String> enabled) {
        for (String key : toolProvider.getMcpClientKeys()) {
            if (!enabled.contains(key)) {
                log.info("Closing MCP server '" + key + "'; not enabled by the current tool setup.");
                toolProvider.closeMcpClient(key);
            }
        }
    }

    /**
     * The tool specifications the provider should currently expose, cached so every token estimate does not
     * pay for another tool listing.
     */
    public List<ToolSpecification> currentToolSpecifications() {
        return cachedToolSpecs;
    }

    private void refreshToolSpecifications() {
        try {
            cachedToolSpecs = toolProvider.provideTools(null).aiServiceTools().stream()
                    .map(AiServiceTool::toolSpecification)
                    .toList();
            log.info("Cached " + cachedToolSpecs.size() + " tool specification(s) for token accounting.");
        } catch (Exception e) {
            cachedToolSpecs = List.of();
            log.log(Level.WARNING,
                    "Could not cache the current tool specifications; tool tokens will be counted as zero.", e);
        }
    }

    public String getEnabledTools() {
        StringBuilder sb = new StringBuilder();
        ToolProviderResult tpr = toolProvider.provideTools(null);
        for (AiServiceTool tool : tpr.aiServiceTools()) {
            sb.append(tool.name());
            sb.append(" ");
        }
        return sb.toString();
    }

    private String getMcpInst(McpClient mcpClient) {
        if (mcpClient == null) {
            return "MCP client not ready.";
        } else if (mcpClient.instructions() == null) {
            return "No instructions for MCP client " + mcpClient.key();
        } else {
            return "MCP client " + mcpClient.key() + " instructions:\n\n" + mcpClient.instructions();
        }
    }

}
