package com.whatif.wiring.web;

import com.whatif.scenario.model.ScenarioInput;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyName;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonNaming;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.exc.InvalidNullException;
import tools.jackson.databind.module.SimpleModule;

/**
 * @RequestBody ScenarioInput(P05·P06)에 자동 적용되는 Jackson 모듈. JacksonStrictConfig가 앱 JsonMapper에 등록한다.
 * - JSON 키는 snake_case (scenario는 순수 Java라 어노테이션 대신 mixin으로)
 * - ScenarioInput.NON_NULL_IF_PRESENT 경로에 키가 있고 값이 null이면 InvalidNullException → 400 VALIDATION_ERROR(field = 경로).
 *   키가 없으면(생략) 통과.
 * 왜 @JsonSetter(nulls = FAIL)를 쓰지 않나: record는 생성자로 만들어지므로 Jackson이 생략된 속성도 null 값 처리기로 채워,
 * 생략까지 실패한다. 그래서 JSON 트리를 먼저 보고 "키가 있고 null"만 거절한다.
 */
public class ScenarioInputJacksonModule extends SimpleModule {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private interface SnakeCase { }

    public ScenarioInputJacksonModule() {
        super("whatif-scenario-input");
        setMixInAnnotation(ScenarioInput.class, SnakeCase.class);
        setMixInAnnotation(ScenarioInput.Schedule.class, SnakeCase.class);
        setMixInAnnotation(ScenarioInput.FeeInput.class, SnakeCase.class);
        setMixInAnnotation(ScenarioInput.TargetAudienceInput.class, SnakeCase.class);
        setMixInAnnotation(com.whatif.scenario.model.AiOptions.class, SnakeCase.class);
        setDeserializerModifier(new ValueDeserializerModifier() {
            @Override
            public ValueDeserializer<?> modifyDeserializer(DeserializationConfig config, BeanDescription.Supplier beanDesc,
                                                           ValueDeserializer<?> deserializer) {
                return beanDesc.getBeanClass() == ScenarioInput.class ? new ExplicitNullGuard(deserializer) : deserializer;
            }
        });
    }

    static final class ExplicitNullGuard extends DelegatingDeserializer {
        ExplicitNullGuard(ValueDeserializer<?> delegate) { super(delegate); }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> newDelegatee) {
            return new ExplicitNullGuard(newDelegatee);
        }

        @Override
        public Object deserialize(JsonParser p, DeserializationContext ctxt) {
            JsonNode tree = ctxt.readTree(p);
            if (tree.isObject()) {
                for (String path : ScenarioInput.NON_NULL_IF_PRESENT) rejectIfExplicitNull(tree, path, ctxt);
            }
            try (JsonParser tp = tree.traverse(ctxt)) {
                tp.nextToken();
                return _delegatee.deserialize(tp, ctxt);
            }
        }

        private static void rejectIfExplicitNull(JsonNode root, String path, DeserializationContext ctxt) {
            String[] seg = path.split("\\.");
            JsonNode parent = root;
            for (int i = 0; i < seg.length - 1; i++) {
                parent = parent.get(seg[i]);
                if (parent == null || !parent.isObject()) return;   // 상위 객체가 생략됐거나 형식이 다르면 여기서 판단하지 않는다
            }
            String leaf = seg[seg.length - 1];
            if (parent.has(leaf) && parent.get(leaf).isNull()) {
                InvalidNullException e = InvalidNullException.from(ctxt, PropertyName.construct(leaf),
                        ctxt.constructType(ScenarioInput.class));
                for (int i = seg.length - 1; i >= 0; i--) e.prependPath(ScenarioInput.class, seg[i]);
                throw e;
            }
        }
    }
}
