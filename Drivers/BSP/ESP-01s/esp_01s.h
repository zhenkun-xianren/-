#ifndef _ESP_01S_H_
#define _ESP_01S_H_

#include "main.h"

#ifdef OS_FREERTOS

#include "FreeRTOS.h"
#include "task.h"
#include "timers.h"
#include "semphr.h"
#include "queue.h"

struct ESPSEND
{
    const char *name;
    int16_t val;
};


#endif

#define ESP01S_UART USART2
#define ESP01S_UART_IRQn                        USART2_IRQn
#define ESP01S_UART_IRQHandler                  USART2_IRQHandler
#define ESP01S_UART_TX_PORT GPIOA
#define ESP01S_UART_TX_GPIO GPIO_PIN_2
#define ESP01S_UART_RX_PORT GPIOA  
#define ESP01S_UART_RX_GPIO GPIO_PIN_3

/*************************************************用户属性区开始****************************************** */



#define ID0 "AID0"
#define ID1 "BID1"
#define ID2 "CID2"
#define ID3 "ID3"
#define ID4 "EID4"
/*************************************************用户属性区结束****************************************** */

typedef enum {
    AT_NONE,
    AT_OK,
    AT_ERROR,
    AT_FAIL,
    AT_READY,
    AT_DATA,
    AT_WIFI_CONNECTED,
} AT_Event;

typedef enum {
    NO_MESSAGE,
    ESP01S_DUMP,
    ESP01S_LED,
    ESP01S_FAN,
    ESP01S_SERVO,
    ESP01S_MESSAGE,
}ESP01_MPEOPERTY;



void ESP01S_Init(uint32_t sclk, uint32_t baudrate);
void esp01s_printf(const char *fmt, ...);
void ESP01S_SendString(const char *str);
void ESP01S_SendData(const char* param,uint16_t val,uint16_t timeout);
BaseType_t ESP01S_RequestSend(const char *param,uint16_t val,TickType_t timeout);
#ifdef OS_FREERTOS
    void esp01s_sendtimer_callback(TimerHandle_t xTimer);
    void esp01s_timer_callback(TimerHandle_t xTimer);
    void ESP01S_SendTask(void *pvParameters);
#endif



#endif /* _ESP_01S_H_ */