#include "esp_01s.h"
#include <stdio.h>
#include <string.h>
#include "system.h"
#include "malloc.h"
#include <stdarg.h>
#include "delay.h"
#include "jsmn.h"
#include <stdlib.h>



#ifdef OS_FREERTOS
    SemaphoreHandle_t esp01sMutex;
    TimerHandle_t esp01s_timer;
    TimerHandle_t esp01s_sendtimer;
    SemaphoreHandle_t esp01sWaitSem;
    QueueHandle_t esp01sSendQueue;
#endif


/*****************************************用户属性修改区域开始***************************************** */



#define WIFI_SSID	    "aaaa"
#define WIFI_PASSWORD	"12345678"
#define DEVICE_ID       "8E642E5IGT" 
#define DEVICE_NAME     "Check"
#define DEVICE_TOKEN	"version=2018-10-31&res=products%2F8E642E5IGT%2Fdevices%2FCheck&et=1898498880&method=md5&sign=Og0l3PMyhiAHS0vKdnjPdg%3D%3D"

#define ESP01S_PRINTF_BUF_SIZE 400
#define ESP01S_REC_LEN 200
#define AT_LINE_LEN 50
#define TOKEN_NUM 14

/*****************************************用户属性修改区域结束***************************************** */

volatile uint8_t g_esp01s_rx_buf[ESP01S_REC_LEN];
volatile static uint8_t *write_p;
volatile static uint8_t *read_p;
volatile uint8_t idle_flag = 0;
static jsmn_parser parser;
static jsmntok_t *tokens;
static uint8_t rec_mode;            // 0: normal 1: json
static uint8_t cur_property;

typedef struct {
    char buf[50];
    uint16_t len;
} AT_Line;

AT_Line line = {0};



/**
 * @brief 读取环形缓冲区的一个字节
 * 
 * @param 1 读取的数据
 * @return 1 有数据读出 0 无数据读出
 */
static uint8_t rb_read_byte(uint8_t *data)
{
    if(read_p == write_p)return 0;
     *data = *read_p;
    read_p++;
    if(read_p == g_esp01s_rx_buf+ESP01S_REC_LEN)read_p = g_esp01s_rx_buf;
    return 1;
}

/**
 * @brief 清空行数据缓冲区
 * 
 * @param 1     无
 * @return      无
 */
static void Clear_Line(void)
{
    memset((void*)&line,0,sizeof(line));
}

/**
 * @brief 从环形缓冲区读取一个JSON字符串
 * 
 * @param 1 目标缓冲区
 * @param 2 目标缓冲区大小
 * @param 3 超时时间（ms）
 * @return 读取的字节数
 */
static uint16_t ReadRingBufferToString(char *dest, uint16_t max_len, uint16_t timeout)
{
    uint16_t count = 0;
    uint8_t ch;
    uint8_t found_start = 0;
    int found_brackets = 0;

    do
    {
        if (!rb_read_byte(&ch)) {
            delay_ms(1);
            timeout--;
            continue;
        }

        if (!found_start) {
            if (ch == '{') {
                found_start = 1;
                found_brackets = 1;
                dest[count++] = ch;
            }
            continue;
        }

        if (count >= max_len - 1) {
            break;
        }

        dest[count++] = ch;

        if (ch == '{') {
            found_brackets++;
        } else if (ch == '}') {
            found_brackets--;
        }

        if (found_brackets == 0) {
            break;  // JSON 完整
        }
    }while(timeout);

    if (found_brackets != 0) {
        return 0;  // 超时或 JSON 不完整
    }

    dest[count] = '\0';
    return count;
}

/**
 * @brief 开启串口接收
 * 
 * @param 1     无
 * @return      无
 */
static void ESP01_StartReceive_IT(void)
{
    ESP01S_UART->CR1 |= USART_CR1_RE;
}

/**
 * @brief 获得一行数据
 * 
 * @param  1    行缓冲区
 * @return 行数据类型
 */
static AT_Event at_parse_line(const AT_Line *line)
{
    if (!strcmp(line->buf, "OK"))
        return AT_OK;
    if (!strcmp(line->buf, "ERROR"))
        return AT_ERROR;
    if (!strcmp(line->buf, "FAIL"))
        return AT_FAIL;
    if (!strcmp(line->buf, "ready"))
        return AT_READY;
    if (!strcmp(line->buf, "WIFI CONNECTED"))
        return AT_WIFI_CONNECTED;
	if (!strcmp(line->buf, "success"))
        return AT_WIFI_CONNECTED;
    return AT_DATA;
}




/**
 * @brief 更新读指针 
 * 
 * @param 1 无
 * @return 无
 */
static void Updata_Read_p(void)
{
    read_p = write_p;
}


/**
 * @brief 获得一个行数据
 * 
 * @param 1 行缓冲区
 * @return 0 无字节可读 1 读取到一行数据
 */

static uint8_t at_read_line(AT_Line *line)
{
    uint8_t ch;
    while (rb_read_byte(&ch))
    {
        /*跳过空结尾*/
        if ((ch == '\r' || ch == '\n')&& line->len == 0){
			continue;
        }
        if (ch == '\r') continue;  // 忽略 CR
        if (ch == '\n') {
            line->buf[line->len] = '\0';
            return 1;  // 得到一行
        }
        if (line->len < AT_LINE_LEN - 1)
            line->buf[line->len++] = ch;
        else
            line->len = 0;  // overflow，丢弃
    }
    return 0;
}

/**
 * @brief 等待OK回复
 * 
 * @param 1 超时时间
 * @return 行数据类型
 */
static uint8_t Wait_OK(uint32_t WaitTick)
{
    uint8_t ret;
    while (!at_read_line(&line))
    {
		WaitTick--;
		if(!WaitTick)return 10;
        delay_ms(1);	
    }
	ret = at_parse_line(&line);
	return ret;
}

/**
 * @brief 等待Wifi连接回复
 * 
 * @param 1 超时时间
 * @return 行数据类型
 */
static uint8_t Wait_Connect(uint32_t WaitTick)
{
    uint8_t ret = 0;
    while (ret != AT_WIFI_CONNECTED)
    {
        ret = at_read_line(&line);
        if(ret)ret = at_parse_line(&line);
		WaitTick--;
		if(!WaitTick)return 10;
        delay_ms(1);	
    }
	return ret;
}

#ifdef OS_FREERTOS
static uint8_t Find_RTOS_OK(uint32_t WaitTick)
{
    uint8_t ret = 0;
    ret = xSemaphoreTake(esp01sWaitSem, WaitTick); //等待信号量
    if (ret == pdTRUE) return AT_OK;
    SendError_Process();//发送错误处理
    return 10; //超时
}
#endif

/**
 * @brief 寻找OK回复
 * 
 * @param 1 超时时间
 * @return 行数据类型
 */
static uint8_t Find_OK(uint32_t WaitTick)
{
    uint8_t ret = 0;
    //uint8_t *sto_read_p = read_p;
    while (ret != AT_OK)
    {
        ret = at_read_line(&line);
        if(ret)
		{
			ret = at_parse_line(&line);
			Clear_Line();
		}
		WaitTick--;
		if(!WaitTick)return 10;
        delay_ms(1);	
    }
	return ret;
}
static void SendError_Process(void)
{
    Updata_Read_p();
	idle_flag = 0;
    xTimerStop(esp01s_timer, 0);
    jsmn_init(&parser);//重置jsmn解析器
}

static void ESP01S_AT_Init(void)
{
	uint8_t ret;
	
    rec_mode = 0;

	esp01s_printf("AT+RST\r\n");
	delay_ms(500);
	esp01s_printf("ATE0\r\n");
	delay_ms(100);
    esp01s_printf("AT+CWQAP\r\n");
	delay_ms(100);
	
	ESP01_StartReceive_IT();
	
	
	esp01s_printf("AT+CWMODE=1\r\n");
	ret = Wait_OK(1000);
    //if(ret != AT_OK)printf("AT+CWMODE_Notok%s\r\n",line.buf);
    Clear_Line();
	
	esp01s_printf("AT+CWDHCP=1,1\r\n");
	ret = Wait_OK(1000);
    //if(ret != AT_OK)printf("AT+CWDHCP_Notok%s\r\n",line.buf);
	Clear_Line();
	
    esp01s_printf("AT+CWJAP=\"%s\",\"%s\"\r\n",WIFI_SSID,WIFI_PASSWORD);
	ret = Wait_Connect(3000);
	//if(ret == AT_WIFI_CONNECTED)printf("Wifi_Connect_Success\r\n");
	//else printf("ret = %d Contect_TimeOut \r\nPlease Check SSID And PassWord \r\n %s\r\n",ret,line.buf);
    Clear_Line();

	ret = Find_OK(1500);
	//if(ret!= AT_OK)printf("Not Find OK\r\n ret = %d\r\n",ret);
    Clear_Line();

    Updata_Read_p();
	esp01s_printf("AT+MQTTUSERCFG=0,1,\"%s\",\"%s\",\"%s\",0,0,\"\"\r\n",DEVICE_NAME,DEVICE_ID,DEVICE_TOKEN);
    ret = Wait_OK(1500);
   // if(ret != AT_OK)printf("AT+MQTTUSERCFG_Notok%s\r\nret = %d\r\n",line.buf,ret);
	Clear_Line();
	
	esp01s_printf("AT+MQTTCONN=0,\"mqtts.heclouds.com\",1883,1\r\n");
    ret = Find_OK(1500);
  //  if(ret != AT_OK)printf("AT+MQTTCONN_Notok%s\r\nret = %d\r\n",line.buf,ret);
	Clear_Line();
	
	esp01s_printf("AT+MQTTSUB=0,\"$sys/%s/%s/thing/property/post/reply\",0\r\n",DEVICE_ID,DEVICE_NAME);
	ret = Wait_OK(1500);
   // if(ret != AT_OK)printf("AT+MQTTSUB%s\r\nret = %d\r\n",line.buf,ret);
	Clear_Line();
	
	esp01s_printf("AT+MQTTSUB=0,\"$sys/%s/%s/thing/property/set\",0\r\n",DEVICE_ID,DEVICE_NAME);
	ret = Wait_OK(1500);
   // if(ret != AT_OK)printf("AT+MQTTSUB%s\r\nret = %d\r\n",line.buf,ret);
	Clear_Line();
	
    rec_mode = 1;
	//printf("Esp01S_Init_Completed\r\n");
}

/**
 * @brief 串口接收中断
 * 
 * @param 1 无
 * @return 无
 */
void ESP01S_UART_IRQHandler(void)
{
    if (ESP01S_UART->SR & USART_SR_RXNE)                /* 接收到数据 */
    {
        BaseType_t xHigherPriorityTaskWoken = pdFALSE;
        if(rec_mode == 1 && idle_flag == 0)
        {	
            idle_flag = 1;
            if(esp01s_timer != NULL)
                xTimerStartFromISR(esp01s_timer,&xHigherPriorityTaskWoken);
        }
        *write_p = ESP01S_UART->DR;
        write_p++;
        if(write_p >= g_esp01s_rx_buf + ESP01S_REC_LEN) write_p = g_esp01s_rx_buf;        
    }
}


void ESP01S_SendData(const char* param,uint16_t val,uint16_t timeout)
{
    uint8_t ret;
    #ifdef OS_FREERTOS
    if (xSemaphoreTake(esp01sMutex, portMAX_DELAY) == pdTRUE)
    {
    #endif

	Updata_Read_p();
	esp01s_printf(
  "AT+MQTTPUB=0,\"$sys/%s/%s/thing/property/post\",""\"{\\\"id\\\":\\\"123\\\"\\,\\\"params\\\":{\\\"%s\\\":{\\\"value\\\":%d\\}\\}}\",0,0\r\n",
		DEVICE_ID,
		DEVICE_NAME,
		param,
		val
	);
    #ifdef OS_FREERTOS
        ret = Find_RTOS_OK(timeout);
        if(ret != AT_OK)
		{
			xSemaphoreGive(esp01sMutex);
			//printf("ESP01SSendTimeout%s\r\nret = %d\r\n",param,ret);
		}
        //else printf("ESP01S_%s_SendSuccess\r\n",param);
    #elif
        ret = Wait_OK(1500);
	    if(ret != AT_OK)printf("Send_Error%s\r\nret = %d\r\n",line.buf,ret);
	    else printf("Esp01s_SendSuccess\r\n");
    #endif

	Clear_Line();
    #ifdef OS_FREERTOS
            xSemaphoreGive(esp01sMutex);
    }
    #endif
}			


/*********************************************用户可编程区开始******************************************************** */
#ifdef OS_FREERTOS
/**
 * @brief 定时器回调函数 进行数据接收处理
 * 
 * @param xTimer
 * @return void
 */
void esp01s_timer_callback(TimerHandle_t xTimer)
{
    int ret;
    uint8_t *buf = ram_malloc(ESP01S_REC_LEN);
	if(buf == NULL) {
        //printf("malloc fail\n");
	}
    ReadRingBufferToString((char *)buf, ESP01S_REC_LEN, 1000);
    //printf(buf,"%s\r\n",buf);
	    // 4. 解析 JSON 字符串
    ret = jsmn_parse(&parser, (const char *)buf, strlen((const char *)buf), tokens, TOKEN_NUM);
    if (ret < 0) {
       // printf("Parsing failed ret = %d\r\n",ret);//-1	JSMN_ERROR_NOMEM	token 数组不够 -2	JSMN_ERROR_INVAL	JSON 格式非法 -3	JSMN_ERROR_PART	JSON 不完整
    }
	// else
	// 	printf("Parsing Success\r\n");

    // 5. 遍历 tokens 来解析 JSON 数据
    for (int i = 0; i < ret; i++) {
        jsmntok_t token = tokens[i];

        // 6. 使用 switch 语句根据 token 类型进行处理
        switch (token.type) {
            case JSMN_STRING:{
				uint8_t* val = ram_malloc(30);
				memcpy(val,buf+token.start,token.end - token.start);
				val[token.end - token.start] = '\0';
				if(!strcmp((const char*)val,"success") && cur_property == ESP01S_MESSAGE)
				{
                   cur_property = NO_MESSAGE;
                   xSemaphoreGive(esp01sWaitSem);
				}
				if(!strcmp((const char*)val,"msg"))
				{
                   cur_property = ESP01S_MESSAGE;
				}
				if(!strcmp((const char*)val,"LED"))
				{
                   cur_property = ESP01S_LED;
				}
				if(!strcmp((const char*)val,"fan"))
				{
                   cur_property = ESP01S_FAN;
				}
				if(!strcmp((const char*)val,"dump"))
				{
                   cur_property = ESP01S_DUMP;
				}
					ram_free(val);
					break;
			}
            case JSMN_PRIMITIVE: {
                // 处理基本类型（如数字、布尔值、null）
                uint8_t *val = ram_malloc(100);
                uint8_t intval;
                memcpy(val, buf + token.start, token.end - token.start);
                val[token.end - token.start] = '\0';
                intval = atoi((const char*)val);
                switch (cur_property)
                {
                    case ESP01S_DUMP:
                        cur_property = NO_MESSAGE;
                
                        break;
//                    case ESP01S_LED:
//                        cur_property = NO_MESSAGE;
//                        led_pwm_set(intval);
//                        printf("LED: %d\n",intval);
//                        break;
//                case MPEOPERTY_MOTOR1_SPEED:
//                        cur_property = NO_MESSAGE; 
//                        tb6612_set_speed(tb6612_get_speed(0),intval);
//                        printf("motor1 speed: %d\n",intval);
//                    break;
//                case MPEOPERTY_MOTOR2_SPEED:
//                        cur_property = NO_MESSAGE;
//                        tb6612_set_speed(intval,tb6612_get_speed(1));
//                        printf("motor2 speed: %d\n",intval);
//                    break;
                default:
                    break;
                }
                ram_free(val);
                break;
            }
            case JSMN_ARRAY:
                //printf("Array token: Start at index %d\r\n", token.start);
                break;
            case JSMN_OBJECT:
                //printf("Object token: Start at index %d\r\n", token.start);
                break;

            default:
                //printf("Unknown token type\n");
                break;
        }

        // 输出每个 token 的详细信息
        //printf("Token %d: Type = %d, Start = %d, End = %d\n", i, token.type, token.start, token.end);
    }
    ram_free(buf);
	idle_flag = 0;
    jsmn_init(&parser);//重置jsmn解析器
    xTimerStop(esp01s_timer, 0);
}


BaseType_t ESP01S_RequestSend(const char *param,
                             uint16_t val,
                             TickType_t timeout)
{
    struct ESPSEND espsend;
    BaseType_t ret;
    espsend.name = param;
    espsend.val = val;
    
    if((ret = xQueueSend(esp01sSendQueue,&espsend,timeout)) != pdTRUE)
	{
        printf("%s RequestSend_Error\r\n",param);
    }
    return ret;
}


void ESP01S_SendTask(void *pvParameters)
{
    struct ESPSEND espSend;
    TickType_t lastWakeTime = xTaskGetTickCount();
    for(;;)
    {
        if(xQueueReceive(esp01sSendQueue,&espSend,portMAX_DELAY) == pdTRUE)
        {
            ESP01S_SendData(espSend.name,espSend.val,100);
            vTaskDelayUntil(&lastWakeTime,pdMS_TO_TICKS(200));   
        }
    }
}

#endif

/********************************************************************************用户可编程区结束******************************************************************************** */

/**
 * @brief Esp01-S 初始化
 * 
 * @param 1 时钟源 波特率
 * @return NULL
 */
 void ESP01S_Init(uint32_t sclk, uint32_t baudrate)
{
    
    RCC->APB1ENR |= RCC_APB1ENR_USART2EN;
    RCC->APB2ENR |= RCC_APB2ENR_IOPAEN;

    sys_gpio_set(ESP01S_UART_TX_PORT, ESP01S_UART_TX_GPIO,
                 SYS_GPIO_MODE_AF, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口TX脚 模式设置 */
    sys_gpio_set(ESP01S_UART_RX_PORT, ESP01S_UART_RX_GPIO,
                 SYS_GPIO_MODE_IN, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口RX脚 必须设置成输入模式 */

    uint32_t temp = (sclk * 1000000 + baudrate / 2) / baudrate;  /* 得到BRR, 采用四舍五入计算 */
    ESP01S_UART->BRR = temp;//设置波特率
    ESP01S_UART->CR1 &= ~USART_CR1_PCE_Msk;//无校验
    ESP01S_UART->CR1 &= ~USART_CR1_M_Msk;//8数据 1停止
    ESP01S_UART->CR1 |= USART_CR1_TE;//发送使能
    ESP01S_UART->CR2 &= ~USART_CR2_STOP_Msk;
    //ESP01S_UART->CR1 |= USART_CR1_IDLEIE;

    /* 使能接收中断 */
    //ESP01S_UART->CR1 |= USART_CR1_RE;
    ESP01S_UART->CR1 |= 1 << 5;    /* RXNEIE = 1, 接收缓冲区非空中断使能 */
    sys_nvic_init(6, 0, ESP01S_UART_IRQn, 4); /* 组2，最低优先级 */

	//g_esp01s_rx_buf = ram_malloc(ESP01S_REC_LEN);
    memset((void*)g_esp01s_rx_buf,0,ESP01S_REC_LEN);
    tokens = ram_malloc(TOKEN_NUM * sizeof(*tokens));//为token分配内存
    memset((void*)tokens,0,TOKEN_NUM * sizeof(*tokens));

	ESP01S_UART->CR1 |= USART_CR1_UE;//串口使能

    write_p = g_esp01s_rx_buf;
	read_p = g_esp01s_rx_buf;
	ESP01S_AT_Init();

    jsmn_init(&parser);//初始化jsmn解析器
}
void esp01s_printf(const char *fmt, ...)
{
    char *buf = ram_malloc(ESP01S_PRINTF_BUF_SIZE);
   va_list args;
   va_start(args, fmt);
   vsnprintf(buf, ESP01S_PRINTF_BUF_SIZE, fmt, args);
   va_end(args);

   ESP01S_SendString(buf);
   ram_free(buf);
}



static void ESP01S_SendChar(char c)
{
    while (!(USART2->SR & USART_SR_TXE));
    USART2->DR = c;
}

void ESP01S_SendString(const char *str)
{
    while (*str)
    {
        ESP01S_SendChar(*str++);
    }
}
