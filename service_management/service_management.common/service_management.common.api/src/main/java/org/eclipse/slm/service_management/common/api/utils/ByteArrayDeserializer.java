package org.eclipse.slm.service_management.common.api.utils;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

import java.util.Base64;

public class ByteArrayDeserializer extends ValueDeserializer<byte[]> {

    @Override
    public byte[] deserialize(JsonParser jsonparser, DeserializationContext arg1) {

        String data = jsonparser.getString();

        try {

            var splitString = data.split("base64,");
            var base64String = "";
            if (splitString.length > 1)
            {
                base64String = splitString[1];
            }
            else
            {
                base64String = data;
            }

            byte[] decodedBytes = Base64.getDecoder().decode(base64String.getBytes("UTF-8"));
            return decodedBytes;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}

