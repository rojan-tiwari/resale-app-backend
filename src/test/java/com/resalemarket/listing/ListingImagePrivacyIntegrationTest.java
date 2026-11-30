package com.resalemarket.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.support.IntegrationTest;
import com.resalemarket.support.TestImages;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** What a seller's phone knows about them must not reach the public pages: the stored and served photo has none of it. */
@IntegrationTest
class ListingImagePrivacyIntegrationTest extends ListingIntegrationSupport {

    private byte[] served(Member seller, String listing) throws Exception {
        String detail = call(get(LISTINGS + "/" + listing), seller).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(detail, "$.images[0].url");
        return mockMvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private static boolean has(byte[] bytes, String text) {
        return new String(bytes, StandardCharsets.ISO_8859_1).contains(text);
    }

    @Test
    void aPhotoWithAPositionIsStoredAndServedWithoutIt() throws Exception {
        Member seller = member("privacyseller");
        String listing = createDraft(seller);
        byte[] original = TestImages.jpegWithLocation(40, 30, 6);
        assertThat(has(original, "GPS-MARKER")).isTrue();

        uploadImages(seller, listing, part("holiday.jpg", "image/jpeg", original)).andExpect(status().isCreated());

        byte[] photo = served(seller, listing);
        assertThat(has(photo, "GPS-MARKER")).as("the position").isFalse();
        assertThat(has(photo, "XMP-MARKER")).as("the XMP packet").isFalse();
        assertThat(has(photo, "COMMENT-MARKER")).as("the comment").isFalse();
        assertThat(ImageIO.read(new ByteArrayInputStream(photo)).getWidth()).isEqualTo(40);
    }

    @Test
    void theOrientationIsKeptSoThePhotoDoesNotTurnSideways() throws Exception {
        Member seller = member("privacyseller2");
        String listing = createDraft(seller);

        uploadImages(seller, listing, part("portrait.jpg", "image/jpeg", TestImages.jpegWithLocation(40, 30, 6))).andExpect(status().isCreated());

        byte[] photo = served(seller, listing);
        int exif = new String(photo, StandardCharsets.ISO_8859_1).indexOf("Exif");
        assertThat(exif).isPositive();
        assertThat(photo[exif + 6 + 8 + 2 + 8 + 1] & 0xFF).as("the orientation value").isEqualTo(6);
    }

    @Test
    void theRecordedSizeIsTheSizeOfWhatIsStoredNotOfWhatWasUploaded() throws Exception {
        Member seller = member("privacyseller3");
        String listing = createDraft(seller);
        byte[] original = TestImages.jpegWithLocation(40, 30, 3);

        uploadImages(seller, listing, part("x.jpg", "image/jpeg", original)).andExpect(status().isCreated());

        Long recorded = jdbc.queryForObject("SELECT size_bytes FROM listing_images i JOIN listings l ON l.id = i.listing_id WHERE l.id = ?::uuid", Long.class, listing);
        assertThat(recorded).isEqualTo(served(seller, listing).length).isLessThan(original.length);
    }

    @Test
    void thePictureKeepsItsSizeAndType() throws Exception {
        Member seller = member("privacyseller4");
        String listing = createDraft(seller);

        uploadImages(seller, listing, part("x.jpg", "image/jpeg", TestImages.jpegWithLocation(64, 48, 1))).andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].width").value(64))
                .andExpect(jsonPath("$[0].height").value(48));
        call(get(LISTINGS + "/" + listing), seller).andExpect(jsonPath("$.images[0].width").value(64));
    }

    @Test
    void aPngIsStoredAndServedAsAPictureOfTheSameSize() throws Exception {
        Member seller = member("privacyseller5");
        String listing = createDraft(seller);

        uploadImages(seller, listing, part("shot.png", "image/png", TestImages.png(30, 20))).andExpect(status().isCreated());

        assertThat(ImageIO.read(new ByteArrayInputStream(served(seller, listing))).getHeight()).isEqualTo(20);
    }

    @Test
    void aFileThatCannotBeCleanedIsRefusedWithAMessageAndNothingIsStored() throws Exception {
        Member seller = member("privacyseller6");
        String listing = createDraft(seller);

        uploadImages(seller, listing, part("cut.jpg", "image/jpeg", TestImages.jpegCutShort()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("images"))
                .andExpect(jsonPath("$.errors[0].message", containsString("cut.jpg")))
                .andExpect(jsonPath("$.errors[0].message", containsString("damaged")));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM listing_images WHERE listing_id = ?::uuid", Integer.class, listing)).isZero();
    }
}
