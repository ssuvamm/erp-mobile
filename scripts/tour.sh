#!/usr/bin/env bash
# Photograph the main screens of the sample workshop into screenshots/tour/, for design review.
# Usage: tour.sh [suffix]   ("dark" for dark mode, "large" for the largest text)
set -uo pipefail
cd "$(dirname "$0")/.."
s="${1:+-$1}"
# A second copy of the app with data of its own, so nobody's real site can end up in a photo:
#   ID_SUFFIX=.look bash scripts/phone.sh install
export ID_SUFFIX=.look
mkdir -p screenshots/tour
p() { bash scripts/phone.sh "$@" || { [[ $? == 3 ]] && exit 3; }; }
snap() { p shot "tour/$1$s"; }
# Every part starts from a fresh sample, so one missed tap cannot spoil the rest.
start() { p open; sleep 2; p tap "Look around with sample data"; sleep 2; }
# The app's own text size and appearance, so the phone's settings are never touched.
shade=Light; [[ "${1:-}" == dark ]] && shade=Dark
size=Normal; [[ "${1:-}" == large ]] && size=Largest
start; p at 945 2230; sleep 2; p tap Appearance; sleep 1; p tap "$shade"; sleep 1
p tap "Text size"; sleep 1; p tap "$size"; sleep 1; snap 20-text-size; p tap Done; sleep 1
p open; sleep 3; snap 00-sign-in
work() { start; p at 405 2230; sleep 2; }
start; snap 01-home
p tap Selling; sleep 2; snap 02-module
p tap "Sales Order"; sleep 2; snap 03-list
p tap "Filters"; sleep 2; snap 04-filters; p back; sleep 1
p tap "SO-26-0147"; sleep 2; snap 05-document
p tap "All sections"; sleep 1; p tap "Activity"; sleep 2; snap 06-activity; p back; sleep 1
p tap "SO-26-0148"; sleep 2; p tap Edit; sleep 1; snap 07-edit
p tap "Ridgeline Motorcycles"; sleep 2; snap 08-link-picker
work; snap 21-work; p tap Production; sleep 2; snap 09-production; p tap "WO-26-0042"; sleep 2; snap 10-work-order
work; p tap "Job cards"; sleep 2; p tap "JC-26-0091"; sleep 2; snap 11-job
p tap "Record output"; sleep 2; p tap "One more"; sleep 1; snap 19-output
work; p tap "Stock check"; sleep 1; p tap "Which item"; sleep 2; p tap "Amber lens"; sleep 2; snap 12-stock
start; p tap Accounts; sleep 2; p tap "Sales Analytics"; sleep 2; snap 13-report
start; p tap "Search orders and items"; sleep 1; p text "ridge"; sleep 2; snap 14-search
start; p at 675 2230; sleep 2; snap 15-alerts
start; p at 945 2230; sleep 2; snap 16-profile
start; p tap Selling; sleep 2; p tap "Sales Order"; sleep 2; p tap "New Sales Order"; sleep 3; snap 17-new
p tap "Add item"; sleep 2; p tap "Find item"; sleep 2; p tap "Amber lens"; sleep 2; snap 18-row
