from notifilter_ml.features import TEXT_BUILDER_VERSION, build_text


def test_builds_the_contract_text():
    item = {
        "app": "com.example.shop",
        "app_label": "Example Shop",
        "category": "promo",
        "channel": "marketing",
        "title": "  Weekend  ",
        "text": " Everything half price ",
    }
    assert build_text(item) == (
        "query: [app: Example Shop] [cat: promo] [channel: marketing] Weekend. Everything half price"
    )


def test_falls_back_for_missing_fields():
    item = {"app": "com.example.shop", "app_label": "", "category": None, "channel": None, "title": None, "text": None}
    assert build_text(item) == "query: [app: com.example.shop] [cat: none] [channel: none] . "


def test_version():
    assert TEXT_BUILDER_VERSION == "v1"
