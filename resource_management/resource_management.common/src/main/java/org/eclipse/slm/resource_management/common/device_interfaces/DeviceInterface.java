package org.eclipse.slm.resource_management.common.device_interfaces;

import java.util.List;

/**
 * An interface of a resource as it is entered through the API or the UI: where a service of the device is reached
 * and which values it offers. It ends up in the resource's AID. Unknown fields in a request are rejected (see
 * {@link DeviceInterfaceMapping#parse}).
 *
 * @param name        name of the interface, {@code ^[a-z][a-z0-9_]{0,31}$} without {@code __}, unique per resource
 * @param title       human readable title, defaults to the name
 * @param protocol    {@code http, https, mqtt, mqtts, modbus-tcp, opcua} or {@code tcp}
 * @param host        host name or IP address, defaults to the IP (or else host name) of the resource
 * @param port        1 to 65535, required
 * @param path        path below the base, only for http and https
 * @param contentType content type, optional
 * @param purposes    IRIs that say what the interface is for, optional
 * @param security    {@code nosec} (default), {@code basic} or {@code bearer}
 * @param dataPoints  values that can be read or written at the interface, optional
 */
public record DeviceInterface(String name, String title, String protocol, String host, Integer port, String path,
                              String contentType, List<String> purposes, String security, List<DataPoint> dataPoints) {

    /**
     * @param name      name of the value, {@code ^[A-Za-z][A-Za-z0-9_]{0,63}$}, unique per interface
     * @param address   where the value is, e.g. an OPC UA node id, a register or a topic
     * @param valueType {@code string, number, integer, boolean}, optional
     * @param unit      unit, optional
     * @param writable  whether the value can be written, default false
     */
    public record DataPoint(String name, String address, String valueType, String unit, Boolean writable) {
    }
}
