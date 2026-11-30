package com.resalemarket.admin;

import static com.resalemarket.listing.ListingRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.resalemarket.listing.ListingIntegrationSupportAccess;
import com.resalemarket.support.IntegrationTest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** Category management end to end against PostgreSQL: the rules, what the public sees, and the trail. */
@IntegrationTest
class AdminCategoryApiIntegrationTest extends ListingIntegrationSupportAccess {

    private static final String CATEGORIES = "/api/v1/admin/categories";
    private static final String PREFIX = "Zz Itest ";

    @AfterEach
    void removeTestCategories() {
        jdbc.update("DELETE FROM listings WHERE category_id IN (SELECT id FROM categories WHERE name LIKE ?)", PREFIX + "%");
        jdbc.update("DELETE FROM categories WHERE parent_id IN (SELECT id FROM categories WHERE name LIKE ?)", PREFIX + "%");
        jdbc.update("DELETE FROM categories WHERE name LIKE ?", PREFIX + "%");
    }

    private ResultActions create(Member by, Integer parentId, String name, String slug) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("parentId", parentId);
        body.put("name", name);
        body.put("slug", slug);
        body.put("icon", "gamepad");
        body.put("description", "Things to play with");
        return postJson(CATEGORIES, by, body);
    }

    private int createdId(ResultActions result) throws Exception {
        return JsonPath.read(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions edit(Member by, int id, Map<String, Object> body) throws Exception {
        return call(put(CATEGORIES + "/" + id).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)), by);
    }

    private ResultActions setActive(Member by, int id, Object active) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("active", active);
        return call(patch(CATEGORIES + "/" + id + "/active").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)), by);
    }

    private int audited(String action, int id) {
        return jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs WHERE action = ? AND target_id = ?", Integer.class, action, String.valueOf(id));
    }

    // --- the door ------------------------------------------------------------------------------------------------------

    @Test
    void onlyAdministratorsMayUseIt() throws Exception {
        Member member = member("acmember");

        call(get(CATEGORIES), null).andExpect(status().isUnauthorized());
        call(get(CATEGORIES), member).andExpect(status().isForbidden());
        create(member, null, PREFIX + "Nope", null).andExpect(status().isForbidden());
        create(null, null, PREFIX + "Nope", null).andExpect(status().isUnauthorized());
        edit(member, 1, Map.of("name", "Nope")).andExpect(status().isForbidden());
        setActive(member, 1, false).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM categories WHERE name LIKE ?", Integer.class, PREFIX + "%")).isZero();
    }

    // --- the tree ------------------------------------------------------------------------------------------------------

    @Test
    void theTreeShowsHiddenCategoriesAndHowManyLiveListingsEachHolds() throws Exception {
        Member administrator = adminMember("acadmin1");
        int root = createdId(create(administrator, null, PREFIX + "Hobbies", null));
        int sub = createdId(create(administrator, root, PREFIX + "Models", null));
        Member seller = member("acseller1");
        rowsFor(seller).insert(row().category("zz-itest-hobbies", "zz-itest-models").title("Model train"));
        rowsFor(seller).insert(row().category("zz-itest-hobbies", "zz-itest-models").title("Model plane"));
        rowsFor(seller).insert(row().category("zz-itest-hobbies", "zz-itest-models").title("Sold model").status("SOLD"));
        setActive(administrator, sub, false).andExpect(status().isOk());

        call(get(CATEGORIES), administrator)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$[?(@.id==" + root + ")].liveListings").value(2))
                .andExpect(jsonPath("$[?(@.id==" + root + ")].children[0].id").value(sub))
                .andExpect(jsonPath("$[?(@.id==" + root + ")].children[0].active").value(false))
                .andExpect(jsonPath("$[?(@.id==" + root + ")].children[0].liveListings").value(2))
                .andExpect(jsonPath("$[?(@.name=='Mobiles & Tablets')].children[0].parentId").isNotEmpty());
    }

    // --- creating ------------------------------------------------------------------------------------------------------

    @Test
    void aNewCategoryIsVisibleToEveryoneAndANewListingMayBeFiledUnderIt() throws Exception {
        Member administrator = adminMember("acadmin2");
        int root = createdId(create(administrator, null, PREFIX + "Toys", null));
        int sub = createdId(create(administrator, root, PREFIX + "Puzzles", null));

        call(get("/api/v1/categories"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id==" + root + ")].slug").value("zz-itest-toys"))
                .andExpect(jsonPath("$[?(@.id==" + root + ")].children[0].id").value(sub));
        Member seller = member("acseller2");
        Map<String, Object> body = listingBody();
        body.put("categoryId", root);
        body.put("subcategoryId", sub);
        postJson("/api/v1/listings", seller, body).andExpect(status().isCreated()).andExpect(jsonPath("$.category.name").value(PREFIX + "Toys"));
        assertThat(audited("CATEGORY_CREATED", root)).isEqualTo(1);
        assertThat(audited("CATEGORY_CREATED", sub)).isEqualTo(1);
    }

    @Test
    void theAddressIsMadeFromTheNameAndNumberedWhenTaken() throws Exception {
        Member administrator = adminMember("acadmin3");

        create(administrator, null, PREFIX + "Zebra", null).andExpect(status().isCreated()).andExpect(jsonPath("$.slug").value("zz-itest-zebra"));
        create(administrator, null, PREFIX + "Zebra!", null).andExpect(status().isCreated()).andExpect(jsonPath("$.slug").value("zz-itest-zebra-2"));
        create(administrator, null, PREFIX + "Zebra?", null).andExpect(status().isCreated()).andExpect(jsonPath("$.slug").value("zz-itest-zebra-3"));
    }

    @Test
    void aNewCategoryGoesLastAmongItsSiblingsUnlessAPositionIsGiven() throws Exception {
        Member administrator = adminMember("acadmin4");
        int max = jdbc.queryForObject("SELECT max(sort_order) FROM categories WHERE parent_id IS NULL", Integer.class);

        create(administrator, null, PREFIX + "Last", null).andExpect(jsonPath("$.sortOrder").value(max + 10));
        Map<String, Object> positioned = new LinkedHashMap<>();
        positioned.put("name", PREFIX + "First");
        positioned.put("sortOrder", 1);
        postJson(CATEGORIES, administrator, positioned).andExpect(status().isCreated()).andExpect(jsonPath("$.sortOrder").value(1));
    }

    @Test
    void theRulesOfCreatingAreEnforced() throws Exception {
        Member administrator = adminMember("acadmin5");
        int root = createdId(create(administrator, null, PREFIX + "Rules", null));
        int sub = createdId(create(administrator, root, PREFIX + "Sub rules", null));

        // a subcategory cannot hold subcategories; an unknown parent is refused
        create(administrator, sub, PREFIX + "Too deep", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("parentId"));
        create(administrator, 999999, PREFIX + "Orphan", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("parentId"));
        // names are unique among siblings whatever the case; the same name under another parent is fine
        create(administrator, null, PREFIX + "RULES", null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFLICT"));
        create(administrator, root, PREFIX + "SUB RULES", null).andExpect(status().isConflict());
        create(administrator, null, PREFIX + "Sub rules", null).andExpect(status().isCreated());
        // an address chosen by hand must be free and well formed
        create(administrator, null, PREFIX + "Fresh", "mobiles-tablets").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("slug"));
        create(administrator, null, PREFIX + "Fresh2", "Not A Slug").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("slug"));
        create(administrator, null, "x", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("name"));
        create(administrator, null, PREFIX + "n".repeat(100), null).andExpect(status().isBadRequest());
        create(administrator, null, null, null).andExpect(status().isBadRequest());
    }

    @Test
    void twoAdministratorsCreatingTheSameNameAtTheSameMomentMakeOneCategory() throws Exception {
        Member first = adminMember("acadmin6");
        Member second = adminMember("acadmin7");

        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (Member by : List.of(first, second)) {
                results.add(pool.submit(() -> create(by, null, PREFIX + "Twin", null).andReturn().getResponse().getStatus()));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM categories WHERE name = ?", Integer.class, PREFIX + "Twin")).isEqualTo(1);
    }

    // --- editing -------------------------------------------------------------------------------------------------------

    @Test
    void anEditChangesWhatWasAskedAndTheTrailSaysWhatChanged() throws Exception {
        Member administrator = adminMember("acadmin8");
        int id = createdId(create(administrator, null, PREFIX + "Old name", null));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", PREFIX + "New name");
        body.put("icon", "star");
        body.put("description", "Fresh text");
        body.put("sortOrder", 7);

        edit(administrator, id, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(PREFIX + "New name"))
                .andExpect(jsonPath("$.slug").value("zz-itest-old-name"))   // not given: kept
                .andExpect(jsonPath("$.icon").value("star"))
                .andExpect(jsonPath("$.sortOrder").value(7));

        String details = jdbc.queryForObject("SELECT details::text FROM admin_audit_logs WHERE action = 'CATEGORY_UPDATED' AND target_id = ?", String.class, String.valueOf(id));
        assertThat(details).contains("Old name").contains("New name").contains("star").contains("\"sortOrder\"");
    }

    @Test
    void anEditThatChangesNothingIsNotOnTheTrail() throws Exception {
        Member administrator = adminMember("acadmin9");
        int id = createdId(create(administrator, null, PREFIX + "Same", null));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", PREFIX + "Same");
        body.put("icon", "gamepad");
        body.put("description", "Things to play with");

        edit(administrator, id, body).andExpect(status().isOk());

        assertThat(audited("CATEGORY_UPDATED", id)).isZero();
    }

    @Test
    void aCategoryCannotMoveAndRenamingIsCheckedAgainstItsSiblings() throws Exception {
        Member administrator = adminMember("acadmin10");
        int root = createdId(create(administrator, null, PREFIX + "Home", null));
        int other = createdId(create(administrator, null, PREFIX + "Away", null));
        int sub = createdId(create(administrator, root, PREFIX + "Kitchen", null));
        createdId(create(administrator, root, PREFIX + "Garden", null));

        Map<String, Object> move = new LinkedHashMap<>();
        move.put("parentId", other);
        move.put("name", PREFIX + "Kitchen");
        edit(administrator, sub, move).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("parentId"));
        edit(administrator, sub, Map.of("name", PREFIX + "garden")).andExpect(status().isConflict());
        edit(administrator, sub, Map.of("name", PREFIX + "KITCHEN")).andExpect(status().isOk());   // its own name, another case
        edit(administrator, 999999, Map.of("name", PREFIX + "Ghost")).andExpect(status().isNotFound());
        edit(administrator, sub, Map.of("name", PREFIX + "Kitchen", "slug", "mobiles-tablets")).andExpect(status().isBadRequest());
    }

    // --- hiding and showing --------------------------------------------------------------------------------------------

    @Test
    void hidingACategoryRemovesItFromThePublicAndFromNewListingsButNotFromListingsThatAlreadyHaveIt() throws Exception {
        Member administrator = adminMember("acadmin11");
        int root = createdId(create(administrator, null, PREFIX + "Seasonal", null));
        int sub = createdId(create(administrator, root, PREFIX + "Winter", null));
        Member seller = member("acseller3");
        UUID existing = rowsFor(seller).insert(row().category("zz-itest-seasonal", "zz-itest-winter").title("Winter coat"));

        setActive(administrator, root, false).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.liveListings").value(1));

        call(get("/api/v1/categories"), null).andExpect(jsonPath("$[*].id", not(hasItem(root))));
        call(get("/api/v1/categories/" + root), null).andExpect(status().isNotFound());
        call(get("/api/v1/categories/" + sub), null).andExpect(status().isNotFound());
        Map<String, Object> body = listingBody();
        body.put("categoryId", root);
        body.put("subcategoryId", sub);
        postJson("/api/v1/listings", seller, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("categoryId"));
        call(get("/api/v1/listings/" + existing), null).andExpect(status().isOk()).andExpect(jsonPath("$.category.name").value(PREFIX + "Seasonal"));
        assertThat(audited("CATEGORY_DEACTIVATED", root)).isEqualTo(1);
    }

    @Test
    void showingItAgainBringsBackWhatWasVisibleBefore() throws Exception {
        Member administrator = adminMember("acadmin12");
        int root = createdId(create(administrator, null, PREFIX + "Cycle", null));
        int visible = createdId(create(administrator, root, PREFIX + "Visible sub", null));
        int hidden = createdId(create(administrator, root, PREFIX + "Hidden sub", null));
        setActive(administrator, hidden, false).andExpect(status().isOk());
        setActive(administrator, root, false).andExpect(status().isOk());

        setActive(administrator, root, true).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));

        call(get("/api/v1/categories/" + root), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.children[*].id", hasItem(visible)))
                .andExpect(jsonPath("$.children[*].id", not(hasItem(hidden))));
        assertThat(audited("CATEGORY_ACTIVATED", root)).isEqualTo(1);
    }

    @Test
    void aSubcategoryCannotBeShownWhileItsParentIsHiddenAndRepeatingAMoveIsHarmless() throws Exception {
        Member administrator = adminMember("acadmin13");
        int root = createdId(create(administrator, null, PREFIX + "Parent", null));
        int sub = createdId(create(administrator, root, PREFIX + "Child", null));
        setActive(administrator, sub, false).andExpect(status().isOk());
        setActive(administrator, root, false).andExpect(status().isOk());

        setActive(administrator, sub, true).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"));
        setActive(administrator, root, false).andExpect(status().isOk());   // already hidden

        assertThat(audited("CATEGORY_DEACTIVATED", root)).as("the repeat is not a second action").isEqualTo(1);
        setActive(administrator, root, null).andExpect(status().isBadRequest());
        setActive(administrator, 999999, true).andExpect(status().isNotFound());
    }

    @Test
    void thePublicCategoryAnswerIsCachedForFiveMinutesOnly() throws Exception {
        call(get("/api/v1/categories"), null).andExpect(header().string("Cache-Control", containsString("max-age=300")));
    }
}
