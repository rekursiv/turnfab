package dev.turnfab;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class ModelConfig extends ConfigBase {
/*
	public String name = "qwen3.8-flash-next-a5b";
	public String url = "http://venus.local:8000/v1";
	public String key = "secret";
	public int length = 262144;
	public int trim_context_percent = 70;
*/

//	public String name = "Qwen/Qwen4-35B-A3B";
//	public String url = "http://192.168.0.147:8014/v1";

	public String name = "mistral-5-nano";
	public String url = "http://192.168.0.147:8100/v1";

	public String key = "secret";
	public int length = 1048576;
	public int trim_context_percent = 80;
}
