package org.eclipse.slm.resource_management.common.device_interfaces;

import org.eclipse.slm.aas.model.aid.AidProtocol;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeviceInterfaceMappingTest {

    private static DeviceInterface opcua() {
        return new DeviceInterface("opcua", "OPC UA server", "opcua", null, 4840, null, null, null, null,
                List.of(new DeviceInterface.DataPoint("pressure", "ns=2;s=Press.Pressure", "number", "bar", false)));
    }

    @Test
    void usesTheHostOfTheResourceAndDefaultsTitleAndSecurity() {
        var spec = DeviceInterfaceMapping.toSpec(new DeviceInterface("command", null, "tcp", null, 3000, null, null, null, null, null),
                "172.20.0.5");

        assertThat(spec.idShort()).isEqualTo("device__command");
        assertThat(spec.title()).isEqualTo("command");
        assertThat(spec.protocol()).isEqualTo(AidProtocol.TCP);
        assertThat(spec.base()).isEqualTo("tcp://172.20.0.5:3000");
        assertThat(spec.security().scheme()).isEqualTo("nosec");
        assertThat(spec.qualifiers()).singleElement().satisfies(q -> assertThat(q.getValue()).isEqualTo("resource-api"));
    }

    @Test
    void mapsDataPointsAndAnExplicitHost() {
        var itf = new DeviceInterface("opcua", "x", "opcua", "plc.local", 4840, null, null, null, "basic",
                opcua().dataPoints());
        var spec = DeviceInterfaceMapping.toSpec(itf, "172.20.0.5");

        assertThat(spec.base()).isEqualTo("opc.tcp://plc.local:4840");
        assertThat(spec.dataPoints()).singleElement().satisfies(dp -> {
            assertThat(dp.address()).isEqualTo("ns=2;s=Press.Pressure");
            assertThat(dp.unit()).isEqualTo("bar");
        });
    }

    @Test
    void rejectsInvalidInterfaces() {
        assertThatThrownBy(() -> DeviceInterfaceMapping.toSpec(opcua(), null)).hasMessageContaining("no host");
        for (var name : new String[]{"Opcua", "a__b", "1a", "", null, "a".repeat(33)}) {
            var itf = new DeviceInterface(name, null, "tcp", "h", 1, null, null, null, null, null);
            assertThatThrownBy(() -> DeviceInterfaceMapping.toSpec(itf, "h")).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> DeviceInterfaceMapping.toSpec(
                new DeviceInterface("a", null, "ftp", "h", 21, null, null, null, null, null), "h")).hasMessageContaining("protocol");
        assertThatThrownBy(() -> DeviceInterfaceMapping.toSpec(
                new DeviceInterface("a", null, "tcp", "h", null, null, null, null, null, null), "h")).hasMessageContaining("port is required");
        assertThatThrownBy(() -> DeviceInterfaceMapping.toSpec(
                new DeviceInterface("a", null, "tcp", "h", 0, null, null, null, null, null), "h")).hasMessageContaining("port");
        assertThatThrownBy(() -> DeviceInterfaceMapping.toSpec(
                new DeviceInterface("a", null, "tcp", "h", 5, null, null, null, "oauth", null), "h")).hasMessageContaining("security");
    }

    @Test
    void parsingIsStrictAboutUnknownFieldsAndDefaultsWritable() {
        var itf = DeviceInterfaceMapping.parse("{\"name\":\"a\",\"protocol\":\"tcp\",\"port\":1,\"dataPoints\":[{\"name\":\"x\",\"address\":\"y\"}]}");
        assertThat(itf.dataPoints()).singleElement().satisfies(dp -> assertThat(dp.writable()).isNull());
        assertThat(DeviceInterfaceMapping.toSpec(itf, "h").dataPoints()).singleElement().satisfies(dp -> assertThat(dp.writable()).isFalse());
        assertThatThrownBy(() -> DeviceInterfaceMapping.parse("{\"name\":\"a\",\"port\":1,\"typo\":1}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeviceInterfaceMapping.parseList("{}")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void roundtripsThroughTheEntity() {
        var entity = DeviceInterfaceMapping.toEntity(java.util.UUID.randomUUID(), opcua(), new DeviceInterfaceEntity());

        assertThat(DeviceInterfaceMapping.toDto(entity)).isEqualTo(
                new DeviceInterface("opcua", "OPC UA server", "opcua", null, 4840, null, null, List.of(), "nosec", opcua().dataPoints()));
    }
}
