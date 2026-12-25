onedev.server.requestChanges = {
	initUpdateSelector: function(callback, fromIndex, toIndex) {
		const $selector = $(".updates-selector");
		const $rows = $selector.find("ul li");
		const $updates = $rows.children("button");
		const $selectRange = $selector.find(".select-range");
		const $cancelRange = $selector.find(".cancel-range");
		let anchor;

		function highlight(from, to) {
			$updates.attr("aria-pressed", "false");
			$updates.slice(from, to + 1).attr("aria-pressed", "true");
		}

		function startRange(index) {
			anchor = index;
			$selector.addClass("selecting-range");
			$selector.find(".first-update").toggle(anchor === undefined);
			$selector.find(".last-update").toggle(anchor !== undefined);
			if (anchor === undefined) {
				$updates.attr("aria-pressed", "false");
				$cancelRange.trigger("focus");
			} else {
				$updates.eq(anchor).addClass("range-start");
				highlight(anchor, anchor);
			}
		}

		function cancelRange() {
			anchor = undefined;
			$selector.removeClass("selecting-range");
			$updates.removeClass("range-start");
			highlight(fromIndex, toIndex);
			$selectRange.trigger("focus");
		}

		highlight(fromIndex, toIndex);
		$selectRange.toggle($updates.length > 1).on("click", function() {
			startRange();
		});
		$cancelRange.on("click", cancelRange);

		$rows.on("mouseenter focusin", function() {
			if (anchor !== undefined) {
				const index = $rows.index(this);
				highlight(Math.min(anchor, index), Math.max(anchor, index));
			}
		});
		$updates.on("click", function(event) {
			const index = $updates.index(this);
			if (anchor !== undefined) {
				if (anchor === index)
					cancelRange();
				else
					callback(Math.min(anchor, index), Math.max(anchor, index));
			} else if ($selector.hasClass("selecting-range") || (event.shiftKey && $updates.length > 1)) {
				startRange(index);
			} else {
				callback(index, index);
			}
		});
	}
};
