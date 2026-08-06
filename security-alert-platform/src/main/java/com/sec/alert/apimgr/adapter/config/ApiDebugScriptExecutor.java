package com.sec.alert.apimgr.adapter.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.script.ScriptEngine;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@RequiredArgsConstructor
public class ApiDebugScriptExecutor {
    private static final int MAX_SCRIPT_LENGTH = 20_000;
    private static final long SCRIPT_TIMEOUT_SECONDS = 3;
    private final ObjectMapper objectMapper;

    public ScriptResult execute(String script, Map<String, Object> variables,
                                Map<String, Object> request, Map<String, Object> response) {
        if (!StringUtils.hasText(script)) {
            return new ScriptResult(Map.copyOf(variables), List.of(), List.of());
        }
        if (script.length() > MAX_SCRIPT_LENGTH) {
            throw new BusinessException(400, "调试脚本不能超过 20000 个字符");
        }
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<ScriptResult> future = executor.submit(() -> evaluate(script, variables, request, response));
            try {
                return future.get(SCRIPT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                throw new BusinessException(400, "调试脚本执行超过 3 秒，已终止");
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                throw new BusinessException(400, "调试脚本执行失败: " + cause.getMessage());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("调试脚本执行已中断");
        }
    }

    private ScriptResult evaluate(String script, Map<String, Object> variables,
                                  Map<String, Object> request, Map<String, Object> response) throws Exception {
        ScriptEngine engine = new NashornScriptEngineFactory()
                .getScriptEngine("--no-java", "--no-syntax-extensions", "--language=es6");
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("variables", new LinkedHashMap<>(variables));
        context.put("request", request == null ? Map.of() : request);
        context.put("response", response == null ? Map.of() : response);
        String bootstrap = """
                var __ctx = JSON.parse(%s);
                var __logs = [];
                var __tests = [];
                var __same = function(a,b){ return JSON.stringify(a) === JSON.stringify(b); };
                var console = {
                  log: function(){ __logs.push(Array.prototype.join.call(arguments, ' ')); },
                  info: function(){ __logs.push(Array.prototype.join.call(arguments, ' ')); },
                  warn: function(){ __logs.push('WARN ' + Array.prototype.join.call(arguments, ' ')); },
                  error: function(){ __logs.push('ERROR ' + Array.prototype.join.call(arguments, ' ')); }
                };
                var pm = {
                  variables: {
                    get: function(name){ return __ctx.variables[name]; },
                    set: function(name,value){ __ctx.variables[name]=value; },
                    unset: function(name){ delete __ctx.variables[name]; }
                  },
                  environment: {
                    get: function(name){ return __ctx.variables[name]; },
                    set: function(name,value){ __ctx.variables[name]=value; },
                    unset: function(name){ delete __ctx.variables[name]; }
                  },
                  request: __ctx.request,
                  response: {
                    code: Number(__ctx.response.status || 0),
                    headers: __ctx.response.headers || {},
                    text: function(){ return String(__ctx.response.body || ''); },
                    json: function(){ return JSON.parse(String(__ctx.response.body || 'null')); }
                  },
                  test: function(name,fn){
                    try { fn(); __tests.push({name:String(name),passed:true}); }
                    catch(error){ __tests.push({name:String(name),passed:false,message:String(error.message || error)}); }
                  },
                  expect: function(actual){
                    return {to:{
                      eql:function(expected){ if(!__same(actual,expected)) throw new Error('期望 '+JSON.stringify(expected)+'，实际 '+JSON.stringify(actual)); },
                      equal:function(expected){ if(actual !== expected) throw new Error('期望 '+expected+'，实际 '+actual); },
                      include:function(expected){ if(String(actual).indexOf(String(expected)) < 0) throw new Error('实际值不包含 '+expected); },
                      be:{above:function(expected){ if(!(Number(actual)>Number(expected))) throw new Error('实际值未大于 '+expected); },
                          below:function(expected){ if(!(Number(actual)<Number(expected))) throw new Error('实际值未小于 '+expected); }}
                    }};
                  }
                };
                """.formatted(objectMapper.writeValueAsString(objectMapper.writeValueAsString(context)));
        engine.eval(bootstrap);
        engine.eval(script);
        String output = String.valueOf(engine.eval(
                "JSON.stringify({variables:__ctx.variables,logs:__logs,tests:__tests})"));
        Map<String, Object> parsed = objectMapper.readValue(output, new TypeReference<>() {});
        Map<String, Object> resultVariables = toStringMap(parsed.get("variables"));
        List<String> logs = new ArrayList<>();
        if (parsed.get("logs") instanceof List<?> values) values.forEach(value -> logs.add(String.valueOf(value)));
        List<Map<String, Object>> assertions = new ArrayList<>();
        if (parsed.get("tests") instanceof List<?> values) {
            for (Object value : values) {
                Map<String, Object> test = toStringMap(value);
                test.put("type", "SCRIPT_TEST");
                test.put("status", Boolean.TRUE.equals(test.get("passed")) ? "SUCCESS" : "FAILED");
                assertions.add(test);
            }
        }
        return new ScriptResult(resultVariables, logs, assertions);
    }

    private Map<String, Object> toStringMap(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
        }
        return result;
    }

    public record ScriptResult(Map<String, Object> variables, List<String> logs,
                               List<Map<String, Object>> assertions) {
    }
}
