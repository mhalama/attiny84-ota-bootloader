#include <string.h>
#include "btstack.h"
#include "ble_msg.h"
#include "ble_tx.h"

#define ACK_HOLD_MS     150     // the chip listens between its transmissions, so a few copies
#define ADV_INTERVAL    0x0020  // 20 ms, the shortest allowed (units of 0.625 ms)
#define CHANNEL_37      0x01
#define QUEUE           4       // power of two
#define WAKE_ALL        0xFFFF
#define WAKE_MAX        8

typedef struct {
    uint16_t device;
    uint32_t counter;
    uint8_t  flags;
} request_t;

static request_t queue[QUEUE];
static volatile uint8_t head, tail;
static volatile bool scheduled;
static btstack_context_callback_registration_t registration;

static uint16_t awake[WAKE_MAX];                // devices with the flag; 0 = free slot
static uint8_t  adv_data[BLE_ACK_ADV_LEN];      // BTstack keeps the pointer
static bool     advertising;
static btstack_timer_source_t stop_timer;

static void stop(btstack_timer_source_t *ts) {
    (void)ts;
    gap_advertisements_enable(0);
    advertising = false;
}

// Runs in the BTstack context, where all its calls belong.
static void apply(void *context) {
    (void)context;
    scheduled = false;
    bool any = false;
    request_t r = {0};
    while (tail != head) {                      // only the newest one counts
        r = queue[tail];
        tail = (tail + 1) & (QUEUE - 1);
        any = true;
    }
    if (!any) return;

    uint8_t len = ble_ack_adv(r.device, r.counter, r.flags, adv_data);
    if (!advertising) {
        bd_addr_t none = {0};
        gap_advertisements_set_params(ADV_INTERVAL, ADV_INTERVAL, 3 /* ADV_NONCONN_IND */, 0, none,
                                      CHANNEL_37, 0);
    }
    gap_advertisements_set_data(len, adv_data);
    if (!advertising) {
        gap_advertisements_enable(1);
        advertising = true;
    }
    btstack_run_loop_remove_timer(&stop_timer);
    btstack_run_loop_set_timer_handler(&stop_timer, stop);
    btstack_run_loop_set_timer(&stop_timer, ACK_HOLD_MS);
    btstack_run_loop_add_timer(&stop_timer);
}

void ble_tx_ack(uint16_t device, uint32_t counter) {
    uint8_t flags = 0;
    for (uint8_t i = 0; i < WAKE_MAX; i++)
        if (awake[i] == device || awake[i] == WAKE_ALL) flags = BLE_ACK_STAY_AWAKE;

    uint8_t next = (head + 1) & (QUEUE - 1);
    if (next == tail) return;                   // full: the chip will repeat
    queue[head] = (request_t){ device, counter, flags };
    __sync_synchronize();
    head = next;
    if (!scheduled) {
        scheduled = true;
        registration.callback = apply;
        btstack_run_loop_execute_on_main_thread(&registration);
    }
}

void ble_tx_stay_awake(uint16_t device, bool on) {
    for (uint8_t i = 0; i < WAKE_MAX; i++)
        if (awake[i] == device) {
            if (!on) awake[i] = 0;
            return;
        }
    if (on)
        for (uint8_t i = 0; i < WAKE_MAX; i++)
            if (!awake[i]) { awake[i] = device; return; }
}
