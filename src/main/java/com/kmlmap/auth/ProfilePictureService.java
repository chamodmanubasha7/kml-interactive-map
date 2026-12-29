package com.kmlmap.auth;

import com.kmlmap.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.regex.Pattern;

/**
 * Profile pictures. An upload must be a real PNG or JPEG image (checked by its first bytes and by decoding
 * it, not by its name). It is cropped to a square and saved again as a new 256 x 256 PNG, so nothing of the
 * uploaded file (metadata, hidden content) is kept. Pictures are only served to their owner.
 */
@Service
public class ProfilePictureService {

    public static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final int SIZE = 256;
    private static final int MAX_SIDE = 8000;
    private static final Pattern STORED_NAME = Pattern.compile("u\\d+-[A-Za-z0-9_-]{16}\\.png");
    private static final Logger log = LoggerFactory.getLogger(ProfilePictureService.class);

    private final Path folder;

    public ProfilePictureService(AuthProperties properties) throws IOException {
        this.folder = properties.profilePictureDir().toAbsolutePath().normalize();
        Files.createDirectories(folder);
    }

    /** Checks, converts and stores the picture; returns the stored file name. */
    public String store(long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("FILE_MISSING", "Choose an image file.");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "IMAGE_TOO_LARGE",
                    "The picture is larger than 5 MB. Choose a smaller image.");
        }
        byte[] bytes;
        try (InputStream in = file.getInputStream()) {
            bytes = in.readNBytes((int) MAX_BYTES + 1);
        } catch (IOException e) {
            throw ApiException.badRequest("INVALID_UPLOAD", "The picture could not be read.");
        }
        if (bytes.length > MAX_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "IMAGE_TOO_LARGE",
                    "The picture is larger than 5 MB. Choose a smaller image.");
        }
        if (!isPng(bytes) && !isJpeg(bytes)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_IMAGE",
                    "Only PNG and JPEG pictures can be used.");
        }
        BufferedImage image = decode(bytes);
        byte[] png = encode(squareThumbnail(image));
        String name = "u" + userId + "-" + Tokens.random(12) + ".png";
        try {
            Path temp = Files.createTempFile(folder, "upload-", ".tmp");
            Files.write(temp, png);
            Files.move(temp, folder.resolve(name), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.error("Could not save a profile picture.", e);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR",
                    "The picture could not be saved on the server. The details are in the server log.");
        }
        return name;
    }

    public Path resolve(String storedName) {
        if (storedName == null || !STORED_NAME.matcher(storedName).matches()) {
            throw ApiException.notFound("There is no profile picture.");
        }
        Path path = folder.resolve(storedName).normalize();
        if (!path.startsWith(folder) || !Files.isRegularFile(path)) {
            throw ApiException.notFound("There is no profile picture.");
        }
        return path;
    }

    /** Deletes a stored picture; a problem is only logged. */
    public void delete(String storedName) {
        if (storedName == null || !STORED_NAME.matcher(storedName).matches()) {
            return;
        }
        try {
            Files.deleteIfExists(folder.resolve(storedName));
        } catch (IOException e) {
            log.warn("Could not delete the profile picture {}.", storedName, e);
        }
    }

    private static boolean isPng(byte[] b) {
        return b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    private static boolean isJpeg(byte[] b) {
        return b.length > 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF;
    }

    /** Reads the size first, so a small file that claims a huge picture is refused before decoding it. */
    private static BufferedImage decode(byte[] bytes) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw unreadable();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 16 || height < 16) {
                    throw ApiException.badRequest("IMAGE_TOO_SMALL", "The picture must be at least 16 x 16 pixels.");
                }
                if (width > MAX_SIDE || height > MAX_SIDE) {
                    throw ApiException.badRequest("IMAGE_TOO_LARGE",
                            "The picture may be at most " + MAX_SIDE + " x " + MAX_SIDE + " pixels.");
                }
                BufferedImage image = reader.read(0);
                if (image == null) {
                    throw unreadable();
                }
                return image;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException api) {
                throw api;
            }
            throw unreadable();
        }
    }

    private static ApiException unreadable() {
        return ApiException.badRequest("INVALID_IMAGE", "The file is not a readable PNG or JPEG picture.");
    }

    private static BufferedImage squareThumbnail(BufferedImage source) {
        int side = Math.min(source.getWidth(), source.getHeight());
        int x = (source.getWidth() - side) / 2;
        int y = (source.getHeight() - side) / 2;
        BufferedImage out = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, SIZE, SIZE, x, y, x + side, y + side, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static byte[] encode(BufferedImage image) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("PNG encoding failed", e);
        }
    }
}
