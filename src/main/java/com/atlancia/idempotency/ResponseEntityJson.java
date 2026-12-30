package com.atlancia.idempotency;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stores and restores {@link ResponseEntity} results. Kept apart from the aspect so that
 * applications without spring-web never load it.
 */
final class ResponseEntityJson {

    // Same layout as 1.x entries. 2.0.0 entries have no statusCodeValue and no usable headers.
    // ALWAYS: an app-wide "non-empty" setting must not turn an empty list, "", 0 or false into no body
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record Stored<T>(Integer statusCodeValue, Object statusCode, Map<String, Object> headers, T body) {
    }

    private ResponseEntityJson() {
    }

    static String write(ObjectMapper objectMapper, Method method, Object result) {
        Stored<Object> stored = null;
        if (result != null) {
            ResponseEntity<?> entity = (ResponseEntity<?>) result;
            Map<String, Object> headers = new LinkedHashMap<>();
            entity.getHeaders().forEach(headers::put);
            // Cookies usually carry session secrets: keep them out of the cache
            headers.keySet().removeIf(HttpHeaders.SET_COOKIE::equalsIgnoreCase);
            stored = new Stored<>(entity.getStatusCode().value(), null, headers, entity.getBody());
        }
        // The declared body type keeps polymorphic type information
        return objectMapper.writerFor(storedType(objectMapper, method)).writeValueAsString(stored);
    }

    static Object read(ObjectMapper objectMapper, Method method, String json) {
        Stored<?> stored = objectMapper.readValue(json, storedType(objectMapper, method));
        if (stored == null) {
            return null;
        }
        HttpHeaders headers = new HttpHeaders();
        int status;
        if (stored.statusCodeValue() != null) {
            status = stored.statusCodeValue();
            if (stored.headers() != null) {
                stored.headers().forEach((name, values) ->
                        ((List<?>) values).forEach(value -> headers.add(name, (String) value)));
            }
            headers.remove(HttpHeaders.SET_COOKIE);
        } else {
            status = HttpStatus.valueOf((String) stored.statusCode()).value();
        }
        return ResponseEntity.status(status).headers(headers).body(stored.body());
    }

    private static JavaType storedType(ObjectMapper objectMapper, Method method) {
        Type bodyType = method.getGenericReturnType() instanceof ParameterizedType type
                ? type.getActualTypeArguments()[0]
                : Object.class;
        var types = objectMapper.getTypeFactory();
        return types.constructParametricType(Stored.class, types.constructType(bodyType));
    }
}
