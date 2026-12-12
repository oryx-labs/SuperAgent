package com.superagent.event.web;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;

/** One WeChat official-account message: plaintext XML, or the XML inside a safe-mode (AES) envelope. */
record WeChatMpMessage(String from, String to, String msgType, String content, String msgId, long createTime,
                       String mediaId, String picUrl, String format, String recognition) {

    static WeChatMpMessage parse(String xml) {
        Element root = root(xml);
        if (root == null) {
            return null;
        }
        return new WeChatMpMessage(text(root, "FromUserName"), text(root, "ToUserName"), text(root, "MsgType"),
                text(root, "Content"), text(root, "MsgId"), number(text(root, "CreateTime")),
                text(root, "MediaId"), text(root, "PicUrl"), text(root, "Format"), text(root, "Recognition"));
    }

    /** The outer envelope's Encrypt element, or null for a plaintext callback. */
    static String encrypted(String xml) {
        return element(xml, "Encrypt");
    }

    static String element(String xml, String tag) {
        Element root = root(xml);
        return root == null ? null : text(root, tag);
    }

    /**
     * Safe-mode callback: AES-256-CBC with the EncodingAESKey, IV being its first 16 bytes. The payload is
     * 16 random bytes, a 4-byte big-endian length, the XML, then the app id.
     */
    static String decrypt(String encodingAesKey, String encrypted) {
        try {
            String padded = encodingAesKey.length() % 4 == 0 ? encodingAesKey
                    : encodingAesKey + "=".repeat(4 - encodingAesKey.length() % 4);
            byte[] key = Base64.getUrlDecoder().decode(padded);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(Arrays.copyOfRange(key, 0, 16)));
            byte[] plain = cipher.doFinal(Base64.getDecoder().decode(encrypted));
            int length = ((plain[16] & 0xFF) << 24) | ((plain[17] & 0xFF) << 16)
                    | ((plain[18] & 0xFF) << 8) | (plain[19] & 0xFF);
            if (length < 0 || 20 + length > plain.length) {
                throw new IllegalArgumentException("malformed WeChat payload");
            }
            return new String(plain, 20, length, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException("微信公众号回调无法解密", e);
        }
    }

    private static Element root(String xml) {
        if (xml == null || xml.isBlank()) {
            return null;
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setExpandEntityReferences(false);
            Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            return doc.getDocumentElement();
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(Element root, String tag) {
        NodeList nodes = root.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent();
    }

    private static long number(String s) {
        try {
            return s == null ? 0 : Long.parseLong(s.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
