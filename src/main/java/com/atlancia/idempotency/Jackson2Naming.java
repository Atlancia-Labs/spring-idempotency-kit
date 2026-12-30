package com.atlancia.idempotency;

import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.cfg.MapperConfig;
import tools.jackson.databind.introspect.AccessorNamingStrategy;
import tools.jackson.databind.introspect.AnnotatedClass;
import tools.jackson.databind.introspect.AnnotatedField;
import tools.jackson.databind.introspect.AnnotatedMethod;

/**
 * Names accessor properties as 1.x (Jackson 2) did: {@code getURL()} is "url", where Jackson 3 says "URL".
 * Wraps the application's own naming so that custom accessor prefixes keep working.
 */
final class Jackson2Naming extends AccessorNamingStrategy.Provider {

    private final AccessorNamingStrategy.Provider delegate;

    Jackson2Naming(AccessorNamingStrategy.Provider delegate) {
        this.delegate = delegate;
    }

    @Override
    public AccessorNamingStrategy forPOJO(MapperConfig<?> config, AnnotatedClass type) {
        return wrap(delegate.forPOJO(config, type));
    }

    @Override
    public AccessorNamingStrategy forBuilder(MapperConfig<?> config, AnnotatedClass builder,
                                             BeanDescription valueType) {
        return wrap(delegate.forBuilder(config, builder, valueType));
    }

    @Override
    public AccessorNamingStrategy forRecord(MapperConfig<?> config, AnnotatedClass type) {
        return wrap(delegate.forRecord(config, type));
    }

    private static AccessorNamingStrategy wrap(AccessorNamingStrategy names) {
        return new AccessorNamingStrategy() {
            @Override
            public String findNameForIsGetter(AnnotatedMethod method, String name) {
                return lowerLeadingCapitals(names.findNameForIsGetter(method, name), name);
            }

            @Override
            public String findNameForRegularGetter(AnnotatedMethod method, String name) {
                return lowerLeadingCapitals(names.findNameForRegularGetter(method, name), name);
            }

            @Override
            public String findNameForMutator(AnnotatedMethod method, String name) {
                return lowerLeadingCapitals(names.findNameForMutator(method, name), name);
            }

            @Override
            public String modifyFieldName(AnnotatedField field, String name) {
                return names.modifyFieldName(field, name);
            }
        };
    }

    private static String lowerLeadingCapitals(String property, String methodName) {
        // A name equal to the method name has no prefix to strip, such as a record component
        if (property == null || property.equals(methodName)) {
            return property;
        }
        char[] chars = property.toCharArray();
        for (int i = 0; i < chars.length && Character.isUpperCase(chars[i]); i++) {
            chars[i] = Character.toLowerCase(chars[i]);
        }
        return new String(chars);
    }
}
