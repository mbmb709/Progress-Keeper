#include <Geode/Geode.hpp>
#include <Geode/modify/MenuLayer.hpp>
#include <Geode/modify/LevelPage.hpp>
#include <Geode/modify/PlayLayer.hpp>
#include <Geode/modify/LevelInfoLayer.hpp>
#include <Geode/modify/LevelSearchLayer.hpp>
#include <Geode/modify/OptionsLayer.hpp>
#include <Geode/modify/CreatorLayer.hpp>
#include <Geode/modify/AccountLayer.hpp>
#include <chrono>
#include <ctime>
#include <set>
#include <algorithm>
#include <Geode/ui/Popup.hpp>
using namespace geode::prelude;

#include <Geode/modify/GJGameLevel.hpp>
#include <Geode/modify/GJBaseGameLayer.hpp>
#include <Geode/modify/GameObject.hpp>
#include <Geode/modify/PauseLayer.hpp>
namespace drill {
bool selected=false, layout=false, showStats=true, checkpoints=false;
int limit=3, rate=2;
constexpr float speeds[]={.25f,.5f,.75f,1.f,1.25f,1.5f,2.f};
PlayLayer* active=nullptr;
GJGameLevel* scratch=nullptr;
int hits=0;
float protection=0, timer=0;
bool finished=false;
float originalScale=1.f;
bool scaled=false;
void clock(bool enabled) {
    auto scheduler=CCDirector::sharedDirector()->getScheduler();
    if(enabled) {
        if(!scaled) { originalScale=scheduler->getTimeScale(); if(!(originalScale>0.f && originalScale<=4.f)) originalScale=1.f; }
        scheduler->setTimeScale(originalScale*speeds[rate]);
        scaled=true;
    } else if(scaled) {
        scheduler->setTimeScale(originalScale);
        scaled=false;
    }
}
bool deco(GameObject* o) {
    return o && !o->m_isTrigger && (o->m_objectType==GameObjectType::Decoration || o->m_isDecoration || o->m_isDecoration2);
}
enum class StartAction { None, Set, Go, Clear };
struct StartPoint {
    Ref<CheckpointObject> pin;
    StartAction action=StartAction::None;
    int percent=0;
    void drop() { pin=nullptr; action=StartAction::None; percent=0; }
    bool valid(PlayLayer* p) {
        if(!pin) return false;
        if(!p || !p->m_checkpointArray || !p->m_checkpointArray->containsObject(pin)) {
            drop(); return false;
        }
        return true;
    }
    void beforeReset(PlayLayer* p) {
        if(!valid(p) || !p->m_isPracticeMode || p->m_isPlatformer) return;
        auto list=p->m_checkpointArray;
        while(list->count() && list->lastObject()!=static_cast<CheckpointObject*>(pin)) {
            auto n=list->count();
            p->removeCheckpoint(false);
            if(list->count()>=n || !valid(p)) break;
        }
    }
    bool process(PlayLayer* p) {
        if(action==StartAction::None) return false;
        auto request=action;
        action=StartAction::None;
        if(!p->m_isPracticeMode || p->m_isPlatformer || p->m_player1->m_isDead) return false;
        if(request==StartAction::Set) {
            auto cp=p->markCheckpoint();
            if(cp && p->m_checkpointArray && p->m_checkpointArray->containsObject(cp)) {
                pin=cp;
                percent=p->getCurrentPercentInt();
            } else {
                Notification::create("Cannot set here - try on solid ground",NotificationIcon::Info)->show();
            }
        } else if(request==StartAction::Go) {
            if(valid(p)) { beforeReset(p); p->resetLevel(); }
        } else if(request==StartAction::Clear) {
            drop();
            p->resetLevelFromStart();
        }
        return true;
    }
};
StartPoint startPos;
void reset() { hits=0; protection=timer=0; finished=false; }
void clear(PlayLayer* layer) {
    if(layer==active) { clock(false); startPos.drop(); active=nullptr; scratch=nullptr; reset(); }
}
bool requestedNative=false;
bool ending=false;
void bind(PlayLayer* layer) {
    if(!layer || !layer->m_level || active==layer || layer->m_hasCompletedLevel ||
       layer->m_level->m_levelType==GJLevelType::Editor) return;
    if(active) clear(active);
    active=layer;
    scratch=layer->m_level;
    requestedNative=false;
    ending=false;
    reset();
}
bool absorb() {
    if(limit<=0 || finished) return false;
    if(protection>0) return true;
    if(hits>=limit) return false;
    ++hits;
    protection=.35f;
    return true;
}
void step(PlayLayer* p,float dt) {
    if(active && active!=p) clear(active);
    if(!p || !p->isRunning() || p->m_isPaused || p->m_hasCompletedLevel) {
        if(scaled) clock(false);
        return;
    }
    if(!p->m_level || !p->m_player1 || !p->m_uiLayer) return;
    if(selected && p!=active) bind(p);
    if(active!=p || ending) return;
    if(finished) {
        ending=true;
        clock(false);
        Notification::create("Practice finished - no save",NotificationIcon::Info)->show();
        p->onQuit();
        return;
    }
    if(!requestedNative) {
        requestedNative=true;
        if(!p->m_isPracticeMode) p->togglePracticeMode(true);
        return;
    }
    clock(true);
    protection-=dt;
    timer+=dt;
    if(startPos.process(p)) { timer=0; return; }
    if(!startPos.valid(p) && checkpoints && p->m_isPracticeMode && !p->m_isPlatformer && timer>=4.f && !p->m_player1->m_isDead) {
        timer=0;
        p->queueCheckpoint();
    }
    auto hud=typeinfo_cast<CCLabelBMFont*>(p->getChildByID("mbmb709.demon-debt/status"));
    if(!hud) {
        hud=CCLabelBMFont::create("PRACTICE","bigFont.fnt");
        hud->setID("mbmb709.demon-debt/status");
        auto size=CCDirector::sharedDirector()->getWinSize();
        hud->setPosition({size.width/2,size.height-32});
        hud->setScale(.36f);
        hud->setColor({255,204,102});
        p->addChild(hud,10000);
    }
    auto status=fmt::format("PRACTICE  {:.2f}x",speeds[rate]);
    if(showStats) status+=fmt::format("  Hits {}/{}",hits,limit);
    if(layout) status+="  Layout";
    if(startPos.valid(p)) status+=fmt::format("  SP {}%",startPos.percent);
    else if(checkpoints && !p->m_isPlatformer) status+="  Auto CP";
    hud->setString(status.c_str());
}
class Tools : public geode::Popup {
    CCLabelBMFont *values[6]{};
    CCLabelBMFont *captions[6]{};
    std::vector<CCMenuItemSpriteExtra*> controls;
    CCLabelBMFont* footer=nullptr;
    void refresh() {
        for(auto item:controls) { item->setVisible(selected); item->setEnabled(selected); }
        values[0]->setString(limit ? fmt::format("{}",limit).c_str() : "OFF");
        values[1]->setString(fmt::format("{:.2f}x",speeds[rate]).c_str());
        values[2]->setString(layout?"ON":"OFF");
        values[3]->setString(showStats?"ON":"OFF");
        values[4]->setString(checkpoints?"ON":"OFF");
        for(int i=0;i<5;++i) { values[i]->setVisible(selected); captions[i]->setVisible(selected); }
        captions[5]->setVisible(true);
        bool later=PlayLayer::get() && (selected!=(active!=nullptr));
        footer->setString(later?(selected?"Practice starts on Resume":"Re-enter for a clean Normal run"):selected?"Practice - No progress or credit":"Normal - Training tools off");
        if(selected && active && active==PlayLayer::get()) {
            if(startPos.action!=StartAction::None) footer->setString("Resume to apply StartPos");
            else if(startPos.valid(active)) footer->setString(fmt::format("StartPos {}% - Clear restarts at 0%",startPos.percent).c_str());
        }
        footer->limitLabelWidth(310,.46f,.2f);
        footer->setColor(selected?ccColor3B{255,201,80}:ccColor3B{124,255,158});
    }
    void action(CCObject* s) {
        int tag=static_cast<CCNode*>(s)->getTag();
        if(tag>=11 && tag<=13) {
            auto p=PlayLayer::get();
            if(!selected || !p || p!=active || !p->m_isPracticeMode || p->m_isPlatformer || !p->m_isPaused) {
                FLAlertLayer::create("StartPos","Select Practice in this panel, resume a classic level, then pause and tap Set Here.","OK")->show();
                return;
            }
            if(tag==12 && !startPos.valid(p)) {
                FLAlertLayer::create("StartPos","Use Set Here, then resume to pin your position first.","OK")->show();
                return;
            }
            if(tag==13 && !startPos.valid(p)) { startPos.drop(); refresh(); return; }
            startPos.action=tag==11?StartAction::Set:tag==12?StartAction::Go:StartAction::Clear;
            refresh(); return;
        }
        switch(tag) {
            case 20: selected=true;break;
            case 21: selected=false; startPos.action=StartAction::None;break;
            case 1: limit=std::max(0,limit-1);break;
            case 2: limit=std::min(10,limit+1);break;
            case 3: rate=std::max(0,rate-1);break;
            case 4: rate=std::min(6,rate+1);break;
            case 5: case 6: layout=!layout;break;
            case 7: case 8: showStats=!showStats;break;
            case 9: case 10: checkpoints=!checkpoints;break;
        }
        auto mod=Mod::get();
        mod->setSavedValue("practice-selected",selected);
        mod->setSavedValue("hit-limit",limit);
        mod->setSavedValue("rate-index",rate);
        mod->setSavedValue("hide-decor",layout);
        mod->setSavedValue("hit-counter",showStats);
        mod->setSavedValue("auto-cp",checkpoints);
        refresh();
    }
    void onClose(CCObject* s) override {
        (void)Mod::get()->saveData();
        Popup::onClose(s);
    }
    bool build() {
        if(!Popup::init(358,294)) return false;
        setTitle("Demon Debt 1.3.2");
        auto text=[](CCNode* parent,const char* str,float x,float y,float scale) {
            auto label=CCLabelBMFont::create(str,"bigFont.fnt");
            label->setScale(scale); label->setPosition({x,y}); parent->addChild(label);
            return label;
        };
        auto add=[&](CCMenu* menu,CCNode* sprite,int tag,float x,float y) {
            auto item=CCMenuItemSpriteExtra::create(sprite,this,menu_selector(Tools::action));
            item->setTag(tag); item->setPosition({x,y}); menu->addChild(item);
            if(tag<=10) controls.push_back(item);
        };
        for(int i=0;i<2;++i) {
            auto b=ButtonSprite::create(i?"Normal":"Practice");
            b->setScale(.73f);
            add(m_buttonMenu,b,20+i,113.f+132*i,236);
        }

        const char* labels[]={"Noclip hits","Speed","Layout","Hit counter","Checkpoints"};
        for(int i=0;i<5;++i) {
            float y=157-28*i;
            auto label=text(m_mainLayer,labels[i],26,y,.45f);
            captions[i]=label;
            label->setAnchorPoint({0,.5f});
            values[i]=text(m_mainLayer,"OFF",242,y,.44f);
            values[i]->setColor({119,228,255});
            for(int j=0;j<2;++j) {
                auto a=CCSprite::createWithSpriteFrameName("GJ_arrow_01_001.png");
                a->setFlipX(j==1); a->setScale(.62f);
                add(m_buttonMenu,a,1+i*2+j,181.f+122*j,y);
            }
        }
        captions[5]=text(m_mainLayer,"StartPos",18,194,.43f);
        captions[5]->setColor({255,211,81});
        captions[5]->setAnchorPoint({0,.5f});
        const char* actions[]={"Set Here","Go","Clear"};
        float xs[]={151,232,303};
        for(int i=0;i<3;++i) {
            auto b=ButtonSprite::create(actions[i]);
            b->setScale(.6f);
            add(m_buttonMenu,b,11+i,xs[i],194);
        }
        footer=text(m_mainLayer,"",179,18,.43f);
        refresh(); return true;
    }
public:
    static void open() {
        auto p=new Tools;
        if(p->build()) { p->autorelease();p->show(); } else delete p;
    }
};
class FloatButton : public CCObject {
public:
    void tap(CCObject*) {
        if(auto p=PlayLayer::get(); p && !p->m_isPaused && !p->m_hasCompletedLevel) return;
        Tools::open();
    }
    void poll(float dt) {
        auto d=CCDirector::sharedDirector();
        auto scene=d->getRunningScene();
        if(!scene || typeinfo_cast<CCTransitionScene*>(scene)) return;
        auto p=PlayLayer::get();
        bool round=p && !p->m_hasCompletedLevel;
        if(round || active) {
            if(auto menu=scene->getChildByID("mbmb709.demon-debt/tools")) menu->setVisible(!round);
            step(p,dt);
            if(round) return;
        }
        auto menu=scene->getChildByID("mbmb709.demon-debt/tools");
        if(!menu) {
            auto m=CCMenu::create(); m->setPosition({0,0});
            m->setID("mbmb709.demon-debt/tools");
            auto icon=GJDifficultySprite::create(6,GJDifficultyName::Short);
            icon->setScale(.82f);
            auto btn=CCMenuItemSpriteExtra::create(icon,this,menu_selector(FloatButton::tap));
            auto size=d->getWinSize();
            btn->setPosition({size.width-23,size.height*.68f}); m->addChild(btn);
            scene->addChild(m,1000);menu=m;
        }
        menu->setVisible(true);
    }
    static void start() {
        static auto instance=new FloatButton;
        static bool started=false;
        if(started) return;
        started=true;
        auto mod=Mod::get();
        selected=mod->getSavedValue<bool>("practice-selected",false);
        limit=std::clamp(mod->getSavedValue<int>("hit-limit",3),0,10);
        rate=std::clamp(mod->getSavedValue<int>("rate-index",2),0,6);
        layout=mod->getSavedValue<bool>("hide-decor",false);
        showStats=mod->getSavedValue<bool>("hit-counter",true);
        checkpoints=mod->getSavedValue<bool>("auto-cp",false);
        CCDirector::sharedDirector()->getScheduler()->scheduleSelector(schedule_selector(FloatButton::poll),instance,.08f,false);
    }
};
}
class $modify(DrillScores,GJGameLevel) {
    void savePercentage(int p,bool practice,int clicks,int attempts,bool valid) {
        if(this!=drill::scratch) GJGameLevel::savePercentage(p,practice,clicks,attempts,valid);
    }
    void saveNewScore(int value,int type,int ticks,int clicks,int coins,std::string inputs,bool save) {
        if(this!=drill::scratch) GJGameLevel::saveNewScore(value,type,ticks,clicks,coins,inputs,save);
    }
};
class $modify(DrillLayout,GameObject) {
    void setVisible(bool visible) {
        if(visible && drill::active && drill::layout && drill::deco(this)) visible=false;
        GameObject::setVisible(visible);
    }
};
class $modify(DrillPause,PauseLayer) {
    void openDrillPanel(CCObject*) { drill::Tools::open(); }
    void customSetup() {
        PauseLayer::customSetup();
        auto menu=CCMenu::create();
        menu->setPosition({0,0});
        auto icon=GJDifficultySprite::create(6,GJDifficultyName::Short);
        icon->setScale(.82f);
        auto button=CCMenuItemSpriteExtra::create(icon,this,menu_selector(DrillPause::openDrillPanel));
        auto size=CCDirector::sharedDirector()->getWinSize();
        button->setPosition({size.width-23,size.height*.68f});
        menu->addChild(button);
        auto shortcut=ButtonSprite::create("StartPos");
        shortcut->setScale(.57f);
        auto start=CCMenuItemSpriteExtra::create(shortcut,this,menu_selector(DrillPause::openDrillPanel));
        start->setID("mbmb709.demon-debt/startpos");
        start->setPosition({size.width-53.f,size.height*.68f-42.f});
        menu->addChild(start);
        addChild(menu,1000);
    }
    void onNormalMode(CCObject* s) {
        if(drill::active) {
            drill::selected=false;
            Mod::get()->setSavedValue("practice-selected",false);
            FLAlertLayer::create("Normal","Exit and enter the level again for a clean run.","OK")->show();
            return;
        }
        PauseLayer::onNormalMode(s);
    }
};

namespace debt {
int last = 0, balance = -1;
bool shown = false;
constexpr int serial(int y,unsigned m,unsigned d) {
    using namespace std::chrono;
    return int(sys_days{year{y}/m/d}.time_since_epoch().count());
}
constexpr int charge(int amount,int oldDay,int today) {
    return today>oldDay ? amount-(today-oldDay) : amount;
}
static_assert(charge(-1,40,40)==-1 && charge(-1,40,43)==-4);
static_assert(charge(-1+3,40,42)==0 && charge(0,42,41)==0);
static_assert(charge(0,serial(2026,12,31),serial(2027,1,1))==-1);
static_assert(charge(0,serial(2028,2,28),serial(2028,3,1))==-2);
int date() {
    auto t = std::time(nullptr);
    std::tm local{};
#ifdef _WIN32
    localtime_s(&local, &t);
#else
    localtime_r(&t, &local);
#endif
    using namespace std::chrono;
    return serial(1900+local.tm_year,local.tm_mon+1,local.tm_mday);
}
void save() {
    auto mod = Mod::get();
    mod->setSavedValue("date", last);
    mod->setSavedValue("balance", balance);
    if (auto result = mod->saveData(); !result)
        log::error("Demon Debt save failed");
}
bool sync() {
    int today = date();
    if (!last) {
        last = Mod::get()->getSavedValue<int>("date",today);
        balance = Mod::get()->getSavedValue<int>("balance",-1);
        if (last == today) save();
    }
    if (today<=last) return false;
    shown=false;
    balance=charge(balance,last,today);
    last = today;
    save();
    return true;
}
bool locked() { sync(); return balance<0; }
std::string value() { return (balance>0 ? "+" : "") + std::to_string(balance); }
using IDs=std::set<std::string>;
constexpr auto dib="hiimjustin000.demons_in_between";
bool asked=false;
bool pending=false;
void keep(IDs& allowed,std::string id) {
    if(!allowed.insert(id).second) return;
    if(auto m=Loader::get()->getInstalledMod(id))
        for(auto const& d:m->getMetadata().getDependencies()) keep(allowed,d.getID());
}
void manage() {
    auto self=Mod::get();
    auto rec=self->getSavedValue<std::string>("recorder","");
    bool restrictMods=balance<0 && !rec.empty() && !self->getSettingValue<bool>("restore");
    IDs allowed;
    keep(allowed,std::string(self->getID()));
    keep(allowed,dib);
    keep(allowed,"geode.node-ids");
    if(!rec.empty()) keep(allowed,rec);
    bool changed=false,failed=false;
    for(auto m:Loader::get()->getAllMods()) {
        if(!m || m->isInternal() || m==self) continue;
        std::string id(m->getID());
        auto flag="paused-"+id;
        bool ours=self->getSavedValue<bool>(flag,false);
        if(restrictMods && !allowed.count(id)) {
            if(!m->shouldLoad()) continue;
            if(m->disable()) {
                self->setSavedValue(flag,true);
                changed=true;
            } else failed=true;
        } else if(ours) {
            if(!m->shouldLoad()) {
                if(!m->enable()) { failed=true; continue; }
                changed=true;
            }
            self->setSavedValue(flag,false);
        }
    }
    if(changed) {
        save();
        pending=true;
    }
    if(failed) Notification::create("Check pending mod changes in Geode",NotificationIcon::Info)->show();
}
class RecorderChoice : public geode::Popup {
    std::vector<std::pair<std::string,std::string>> list;
    size_t index=0;
    CCLabelBMFont* nameLabel=nullptr;
    CCLabelBMFont* idLabel=nullptr;
    void refresh() {
        nameLabel->setString(list[index].first.c_str());
        nameLabel->limitLabelWidth(224,0.64f,0.15f);
        idLabel->setString(list[index].second.c_str());
        idLabel->limitLabelWidth(224,0.5f,0.12f);
    }
    void moveChoice(CCObject* sender) {
        index=(index+list.size()+static_cast<CCNode*>(sender)->getTag())%list.size();
        refresh();
    }
    void confirm(CCObject* s) {
        Mod::get()->setSavedValue("recorder",list[index].second);
        save();
        manage();
        onClose(s);
    }
    bool setupChoice() {
        if(!Popup::init(360,215)) return false;
        setTitle("Choose your recorder");
        for(auto m:Loader::get()->getAllMods()) {
            if(!m || m->isInternal() || m==Mod::get() || m->getID()==dib || m->getID()=="geode.node-ids") continue;
            std::string name(m->getName()), id(m->getID());
            list.emplace_back(name,id);
        }
        std::sort(list.begin(),list.end());
        list.emplace_back("No recorder","none");
        auto previous=Mod::get()->getSavedValue<std::string>("recorder","");
        for(size_t i=0;i<list.size();++i) {
            auto const& [n,id]=list[i];
            if(id==previous || (previous.empty() && (n.find("Record")!=std::string::npos || id.find("completion")!=std::string::npos))) {index=i;break;}
        }
        auto label=[&](const char* text,float y,float scale) {
            auto l=CCLabelBMFont::create(text,"bigFont.fnt");
            l->setPosition({180,y}); l->setScale(scale); m_mainLayer->addChild(l); return l;
        };
        label("Keep this mod and Demons In Between",161,.39f);
        nameLabel=label("",125,.6f);
        idLabel=label("",102,.4f);
        label("Other mods pause in debt after restart.",72,.38f);
        for(int dir:{-1,1}) {
            auto icon=CCSprite::createWithSpriteFrameName("GJ_arrow_01_001.png");
            icon->setFlipX(dir>0); icon->setScale(.75f);
            auto btn=CCMenuItemSpriteExtra::create(icon,this,menu_selector(RecorderChoice::moveChoice));
            btn->setTag(dir); btn->setPosition({180.f+dir*148.f,115}); m_buttonMenu->addChild(btn);
        }
        auto ok=CCMenuItemSpriteExtra::create(ButtonSprite::create("Apply"),this,menu_selector(RecorderChoice::confirm));
        ok->setPosition({180,34}); m_buttonMenu->addChild(ok);
        refresh(); return true;
    }
public:
    static void open() {
        auto p=new RecorderChoice;
        if(p->setupChoice()) { p->autorelease(); p->show(); }
        else delete p;
    }
};

void popup() {
    sync();
    auto msg = balance<0 ? fmt::format("Finish <cr>{}</c> new Demon{} to unlock GD.",-balance,balance==-1?"":"s") :
        balance==0 ? std::string("<cg>All paid up!</c> GD unlocked.") :
        fmt::format("<cg>{}</c> midnight{} covered.",balance,balance==1?"":"s");
    auto alert = FLAlertLayer::create(nullptr, "Demon Debt",
        "\n\n\n"+msg+"\n<cy>-1</c> at local midnight. <cg>+1</c> per first clear.", "OK", nullptr, 340.f);
    auto size = CCDirector::sharedDirector()->getWinSize();
    CCPoint center{size.width*.5f,size.height*.5f};
    auto icon = GJDifficultySprite::create(6,GJDifficultyName::Short);
    icon->setPosition(center + CCPoint{-34,22});
    alert->m_mainLayer->addChild(icon,10);
    auto label = CCLabelBMFont::create(value().c_str(),"bigFont.fnt");
    label->setPosition(center + CCPoint{25,22});
    label->setColor(balance<0 ? ccColor3B{255,85,80}:ccColor3B{110,255,140});
    label->limitLabelWidth(78.f,1.f,.35f);
    alert->m_mainLayer->addChild(label,10);
    alert->setID("demon-debt-status");
    alert->show();
}
bool block() {
    if (!locked()) return false;
    popup(); return true;
}
bool demon(GJGameLevel* l) {
    return l && l->m_levelType!=GJLevelType::Main && l->m_levelType!=GJLevelType::Editor
        && l->m_levelID.value()>0 && l->m_stars.value()==10
        && (l->m_demon.value()!=0 || int(l->m_difficulty)>=6);
}
std::string key(int id) { return "clear-"+std::to_string(id); }
bool fresh(GJGameLevel* l) {
    if(!demon(l)) return false;
    int id=l->m_levelID.value();
    auto stats=GameStatsManager::sharedState();
    auto saved=GameLevelManager::sharedState()->getSavedLevel(id);
    return !Mod::get()->hasSavedValue(key(id)) && l->m_normalPercent.value()<100
        && (!saved || saved->m_normalPercent.value()<100)
        && !stats->hasCompletedOnlineLevel(id) && !stats->hasCompletedLevel(l)
        && !stats->hasCompletedDemonLevel(l) && !stats->hasCompletedGauntletLevel(id);
}
void filter(GJSearchObject* q) {
    if (!q) return;
    q->m_searchType=SearchType::Search;
    q->m_difficulty="-2";
    q->m_uncompletedFilter=false;
    q->m_starFilter=false;
    q->m_completedFilter=q->m_noStarFilter=false;
}
void browse() {
    auto q=GJSearchObject::create(SearchType::Search,"");
    filter(q);
    CCDirector::sharedDirector()->replaceScene(CCTransitionFade::create(.35f,LevelBrowserLayer::scene(q)));
}
}
class $modify(DebtMenu, MenuLayer) {
    struct Fields { Ref<CCMenuItem> lockedButton; };
    void syncModsButton() {
        auto& blocked=m_fields->lockedButton;
        if(debt::balance>=0) {
            if(blocked) {
                blocked->setEnabled(true);
                blocked=nullptr;
            }
            return;
        }
        auto node=getChildByIDRecursive("geode.loader/geode-button");
        if(!node) node=getChildByIDRecursive("geode-button");
        auto button=typeinfo_cast<CCMenuItem*>(node);
        if(button && button->isEnabled()) {
            blocked=button;
            button->setEnabled(false);
        }
    }
    void afterMenuSetup(float) { syncModsButton(); }
    bool init() {
        if(!MenuLayer::init()) return false;
        drill::FloatButton::start();
        debt::sync();
        debt::manage();
        syncModsButton();
        scheduleOnce(schedule_selector(DebtMenu::afterMenuSetup),0.f);
        schedule(schedule_selector(DebtMenu::tickDebt),.5f);
        return true;
    }
    void tickDebt(float) {
        bool changed=debt::sync();
        syncModsButton();
        if(changed || !debt::shown) {
            debt::manage();
            debt::shown=true;
            debt::popup();
            return;
        }
        auto scene=CCDirector::sharedDirector()->getRunningScene();
        if(!scene || scene->getChildByID("demon-debt-status")) return;
        auto self=Mod::get();
        if(!debt::asked && !self->getSettingValue<bool>("restore") &&
            ((debt::balance<0 && self->getSavedValue<std::string>("recorder","").empty()) ||
            self->getSettingValue<bool>("choose"))) {
            debt::asked=true;
            self->setSettingValue<bool>("choose",false);
            debt::RecorderChoice::open();
        } else if(debt::pending) {
            debt::pending=false;
            FLAlertLayer::create("Restart Geode","Restart to apply mod changes. Only mods paused by Demon Debt are restored at zero.","OK")->show();
        }
    }
    void onPlay(CCObject* s) {
        if(debt::locked()) return debt::browse();
        MenuLayer::onPlay(s);
    }
    void onCreator(CCObject* s) {
        if(debt::locked()) {
            CCDirector::sharedDirector()->replaceScene(CCTransitionFade::create(.35f,LevelSearchLayer::scene(0)));
            return;
        }
        MenuLayer::onCreator(s);
    }
    void onFacebook(CCObject* s) { if(!debt::block()) MenuLayer::onFacebook(s); }
    void onDiscord(CCObject* s) { if(!debt::block()) MenuLayer::onDiscord(s); }
    void onTwitter(CCObject* s) { if(!debt::block()) MenuLayer::onTwitter(s); }
    void onTwitch(CCObject* s) { if(!debt::block()) MenuLayer::onTwitch(s); }
    void onYouTube(CCObject* s) { if(!debt::block()) MenuLayer::onYouTube(s); }
    void onNewgrounds(CCObject* s) { if(!debt::block()) MenuLayer::onNewgrounds(s); }
    void onRobTop(CCObject* s) { if(!debt::block()) MenuLayer::onRobTop(s); }
    void onGarage(CCObject* s) { if(!debt::block()) MenuLayer::onGarage(s); }
    void onMyProfile(CCObject* s) { if(!debt::block()) MenuLayer::onMyProfile(s); }
    void onDaily(CCObject* s) { if(!debt::block()) MenuLayer::onDaily(s); }
    void onStats(CCObject* s) { if(!debt::block()) MenuLayer::onStats(s); }
    void onAchievements(CCObject* s) { if(!debt::block()) MenuLayer::onAchievements(s); }
    void onOptions(CCObject* s) { if(!debt::block()) MenuLayer::onOptions(s); }
    void onNews(CCObject* s) { if(!debt::block()) MenuLayer::onNews(s); }
};
class $modify(DebtPage,LevelPage) {
    void onPlay(CCObject* s) { if(!debt::block()) LevelPage::onPlay(s); }
};
class $modify(DebtOptions,OptionsLayer) {
    void onAccount(CCObject* s) { if(!debt::block()) OptionsLayer::onAccount(s); }
};
class $modify(DebtAccount,AccountLayer) {
    void onMore(CCObject* s) { if(!debt::block()) AccountLayer::onMore(s); }
    void onLogin(CCObject* s) { if(!debt::block()) AccountLayer::onLogin(s); }
};
class $modify(DebtCreator,CreatorLayer) {
    void onAdventureMap(CCObject* s) { if(!debt::block()) CreatorLayer::onAdventureMap(s); }
    void onChallenge(CCObject* s) { if(!debt::block()) CreatorLayer::onChallenge(s); }
    void onDailyLevel(CCObject* s) { if(!debt::block()) CreatorLayer::onDailyLevel(s); }
    void onEventLevel(CCObject* s) { if(!debt::block()) CreatorLayer::onEventLevel(s); }
    void onFeaturedLevels(CCObject* s) { if(!debt::block()) CreatorLayer::onFeaturedLevels(s); }
    void onGauntlets(CCObject* s) { if(!debt::block()) CreatorLayer::onGauntlets(s); }
    void onLeaderboards(CCObject* s) { if(!debt::block()) CreatorLayer::onLeaderboards(s); }
    void onMapPacks(CCObject* s) { if(!debt::block()) CreatorLayer::onMapPacks(s); }
    void onMyLevels(CCObject* s) { if(!debt::block()) CreatorLayer::onMyLevels(s); }
    void onPaths(CCObject* s) { if(!debt::block()) CreatorLayer::onPaths(s); }
    void onSavedLevels(CCObject* s) { if(!debt::block()) CreatorLayer::onSavedLevels(s); }
    void onSecretVault(CCObject* s) { if(!debt::block()) CreatorLayer::onSecretVault(s); }
    void onTopLists(CCObject* s) { if(!debt::block()) CreatorLayer::onTopLists(s); }
    void onTreasureRoom(CCObject* s) { if(!debt::block()) CreatorLayer::onTreasureRoom(s); }
    void onWeeklyLevel(CCObject* s) { if(!debt::block()) CreatorLayer::onWeeklyLevel(s); }
};
#include <Geode/modify/CCMenuItemSpriteExtra.hpp>
#include <Geode/modify/LevelBrowserLayer.hpp>
#include "ladder.hpp"
namespace laddersearch {
bool backup=true;
bool matches(int actual,int tier,bool extra) {
    return actual==tier || (tier==20 && !extra && actual>=20);
}
class Pager : public CCMenu {
    LevelBrowserLayer* browser=nullptr;
    std::vector<int> ids;
    int page=0, tier=0;
    CCLabelBMFont* label=nullptr;
    CCMenuItemSpriteExtra *prev=nullptr,*next=nullptr;
public:
    bool prepare(int t) {
        if(!CCMenu::init()) return false;
        tier=t;
        auto mod=Loader::get()->getLoadedMod(debt::dib);
        bool extra=!mod || mod->getSettingValue<bool>("enable-extra-difficulties");
        for(auto const& entry:ladder) if(matches(entry[1],t,extra)) ids.push_back(entry[0]);
        std::reverse(ids.begin(),ids.end());
        return !ids.empty();
    }
    GJSearchObject* query() {
        auto q=GJSearchObject::create(SearchType::Type19);
        std::string list;
        for(int i=page*10;i<(page+1)*10 && i<int(ids.size());++i) {
            if(!list.empty()) list+=',';
            list+=std::to_string(ids[i]);
        }
        q->m_searchQuery=list;
        return q;
    }
    void updateLabel() {
        int count=(int(ids.size())+9)/10;
        label->setString(fmt::format("DIB {}   {}/{}   ({} levels)",tier,page+1,count,ids.size()).c_str());
        label->limitLabelWidth(150,.4f,.22f);
        prev->setVisible(page>0);
        next->setVisible(page+1<count);
    }
    void change(CCObject* sender) {
        int n=page+static_cast<CCNode*>(sender)->getTag();
        if(n<0 || n*10>=int(ids.size())) return;
        page=n;
        updateLabel();
        browser->loadPage(query());
    }
    void attach(LevelBrowserLayer* b) {
        browser=b;
        auto size=CCDirector::sharedDirector()->getWinSize();
        setPosition({size.width/2,18});
        label=CCLabelBMFont::create("DIB","bigFont.fnt");addChild(label);
        for(int dir:{-1,1}) {
            auto a=CCSprite::createWithSpriteFrameName("GJ_arrow_01_001.png");
            a->setScale(.58f);a->setFlipX(dir>0);
            auto btn=CCMenuItemSpriteExtra::create(a,this,menu_selector(Pager::change));
            btn->setTag(dir);btn->setPosition({dir*94.f,0});addChild(btn);
            if(dir<0) prev=btn; else next=btn;
        }
        updateLabel();
        b->addChild(this,100);
    }
};
}
class $modify(DebtTierClick,CCMenuItemSpriteExtra) {
    void activate() {
        int tier=getTag();
        bool dibButton=tier>=1 && tier<=30 && std::string_view(getID()).starts_with("search-button-");
        if(dibButton) {
            for(auto node=getParent();node;node=node->getParent()) {
                if(node->getID()!="DIBSearchPopup") continue;
                if(!laddersearch::backup) break;
                auto pager=new laddersearch::Pager;
                if(!pager->prepare(tier)) {delete pager;break;}
                pager->autorelease();
                auto browser=LevelBrowserLayer::create(pager->query());
                if(!browser) break;
                pager->attach(browser);
                auto scene=CCScene::create();
                scene->addChild(browser);
                CCDirector::sharedDirector()->pushScene(CCTransitionFade::create(.25f,scene));
                return;
            }
        }
        CCMenuItemSpriteExtra::activate();
    }
};

class $modify(DebtSearch,LevelSearchLayer) {
    void toggleDIB(CCObject* sender) {
        laddersearch::backup=!laddersearch::backup;
        static_cast<CCLabelBMFont*>(static_cast<CCMenuItemSpriteExtra*>(sender)->getNormalImage())->setString(laddersearch::backup?"DIB: Local":"DIB: Live");
        Notification::create(laddersearch::backup?"DIB local list":"DIB original search",NotificationIcon::Info)->show();
    }
    bool init(int type) {
        if(!LevelSearchLayer::init(type)) return false;
        if(Loader::get()->getLoadedMod(debt::dib)) {
            auto m=CCMenu::create();m->setPosition({0,0});
            auto label=CCLabelBMFont::create(laddersearch::backup?"DIB: Local":"DIB: Live","goldFont.fnt");
            label->setScale(.48f);
            auto btn=CCMenuItemSpriteExtra::create(label,this,menu_selector(DebtSearch::toggleDIB));
            btn->setPosition({98,CCDirector::sharedDirector()->getWinSize().height-19});
            m->addChild(btn); addChild(m,50);
        }
        return true;
    }
    void toggleDifficulty(CCObject* s) {
        auto button = typeinfo_cast<CCNode*>(s);
        bool demon = button && (button->getID() == "demon-filter-button" ||
            (button->getID().empty() && (button->getTag() == 6 || button->getTag() == -2)));
        if(debt::locked() && !demon) {
            Notification::create("Select Demon while in debt",NotificationIcon::Info)->show();
            return;
        }
        LevelSearchLayer::toggleDifficulty(s);
    }
    void onSearchUser(CCObject* s) { if(!debt::block()) LevelSearchLayer::onSearchUser(s); }
    GJSearchObject* getSearchObject(SearchType type, std::string query) {
        auto original=LevelSearchLayer::getSearchObject(type,query);
        if(!debt::locked() || !original || original->m_searchType==SearchType::Type19) return original;
        auto clean=GJSearchObject::create(SearchType::Search,original->m_searchQuery);
        debt::filter(clean);
        if(original->m_difficulty=="-2") clean->m_demonFilter=original->m_demonFilter;
        return clean;
    }
};
// The Live mode passes the original DIB request through unchanged.
class $modify(DebtInfo,LevelInfoLayer) {
    void onPlay(CCObject* s) {
        if(debt::locked() && !debt::fresh(m_level)) {
            FLAlertLayer::create("Demon Debt",debt::demon(m_level) ? "Already completed. Pick another Demon." : "Choose a rated online Demon.","OK")->show();
            return;
        }
        LevelInfoLayer::onPlay(s);
    }
    void onGarage(CCObject* s) { if(!debt::block()) LevelInfoLayer::onGarage(s); }
    void onEdit(CCObject* s) { if(!debt::block()) LevelInfoLayer::onEdit(s); }
};
class $modify(DebtPlay,PlayLayer) {
    struct Fields {
        int candidate=0;
        bool leaving=false;
        bool allowed=false;
        bool assisted=false;
    };
    bool init(GJGameLevel* l,bool skip) {
        bool eligible=debt::fresh(l);
        if(!PlayLayer::init(l,skip)) return false;
        m_fields->allowed=eligible;
        if(eligible) m_fields->candidate=l->m_levelID.value();
        if(drill::selected && l && l->m_levelType!=GJLevelType::Editor) {
            m_fields->assisted=true;
            drill::bind(this);
        }
        schedule(schedule_selector(DebtPlay::checkDebt),.25f);
        return true;
    }
    void resume() {
        if(drill::selected && !m_hasCompletedLevel && m_level && m_level->m_levelType!=GJLevelType::Editor) {
            m_fields->assisted=true;
            drill::bind(this);
        }
        PlayLayer::resume();
    }
    void pauseGame(bool blur) {
        if(drill::active==this) drill::clock(false);
        PlayLayer::pauseGame(blur);
    }
    void onQuit() {
        if(drill::active==this) {
            drill::ending=true;
            drill::clock(false);
        }
        PlayLayer::onQuit();
    }
    void togglePracticeMode(bool enable) {
        if(!enable && drill::active==this && !drill::ending) return;
        if(enable && drill::selected && m_level && m_level->m_levelType!=GJLevelType::Editor) {
            m_fields->assisted=true;
            drill::bind(this);
            drill::requestedNative=true;
        }
        PlayLayer::togglePracticeMode(enable);
    }
    void resetLevel() {
        if(drill::active==this && !drill::ending && !drill::finished) {
            drill::startPos.beforeReset(this);
            drill::reset();
        }
        PlayLayer::resetLevel();
    }
    void destroyPlayer(PlayerObject* p,GameObject* hazard) {
        if(drill::active==this && !drill::ending && (!hazard || hazard!=m_anticheatSpike)
           && p && !p->m_isDead && drill::absorb()) return;
        PlayLayer::destroyPlayer(p,hazard);
    }
    void playEndAnimationToPos(CCPoint pos) {
        if(drill::active==this || m_fields->assisted) { drill::finished=true;return; }
        PlayLayer::playEndAnimationToPos(pos);
    }
    void playPlatformerEndAnimationToPos(CCPoint pos,bool instant) {
        if(drill::active==this || m_fields->assisted) { drill::finished=true;return; }
        PlayLayer::playPlatformerEndAnimationToPos(pos,instant);
    }
    void onExit() {
        if(drill::active==this) drill::clock(false);
        PlayLayer::onExit();
        drill::clear(this);
    }
    void checkDebt(float) {
        if(drill::active==this) m_fields->assisted=true;
        if(!m_fields->leaving && !m_fields->allowed && !m_hasCompletedLevel && debt::locked()) {
            m_fields->leaving=true;
            onQuit();
        }
    }
    void levelComplete() {
        if(drill::active==this || m_fields->assisted) { drill::finished=true;return; }
        int id=m_fields->candidate;
        bool valid=id && !m_isPracticeMode && !m_isTestMode && debt::demon(m_level)
            && id==m_level->m_levelID.value() && !Mod::get()->hasSavedValue(debt::key(id));
        PlayLayer::levelComplete();
        if(valid && m_level->m_normalPercent.value()>=100 && GameStatsManager::sharedState()->hasCompletedLevel(m_level)) {
            debt::sync();
            Mod::get()->setSavedValue(debt::key(id),true);
            ++debt::balance;
            if(debt::balance==0) debt::manage();
            debt::save();
            m_fields->candidate=0;
            Notification::create("Demon +1   |   "+debt::value(),NotificationIcon::Success)->show();
        }
    }
};
